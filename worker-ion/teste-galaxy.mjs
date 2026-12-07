const prazo = 10 * 60_000;
const retencaoResultado = 24 * 60 * 60_000;
const idValido = /^[0-9a-f-]{36}$/;
const tokenValido = /^[0-9a-f]{64}$/;

function hex(bytes) {
  return Array.from(bytes, byte => byte.toString(16).padStart(2, "0")).join("");
}

async function hash(token) {
  return hex(new Uint8Array(await crypto.subtle.digest("SHA-256", new TextEncoder().encode(token))));
}

function json(data, status = 200) {
  return Response.json(data, { status, headers: { "Cache-Control": "no-store" } });
}

export async function testeGalaxy(request, db, { id, aparelho }) {
  if (!db) return json({ erro: "Banco de testes indisponível." }, 503);
  const metodo = request.method;
  if (!(aparelho ? metodo === "GET" || metodo === "POST" : id ? metodo === "GET" : metodo === "POST")) {
    return json({ erro: "Método indisponível." }, 405);
  }
  if (id && !idValido.test(id)) return json({ erro: "Teste inválido." }, 404);
  const token = aparelho ? request.headers.get("Authorization")?.match(/^Bearer ([0-9a-f]{64})$/)?.[1] : null;
  if (aparelho && (!id || !token)) return json({ erro: "Credencial do teste ausente." }, 401);

  await db.prepare(`CREATE TABLE IF NOT EXISTS ion_galaxy_testes (
    id TEXT PRIMARY KEY, token_hash TEXT NOT NULL, desafio TEXT NOT NULL,
    expira INTEGER NOT NULL, concluido INTEGER, saida TEXT
  )`).run();

  const agora = Date.now();
  const limiteResultado = agora - retencaoResultado;
  if (!id) {
    const id = crypto.randomUUID();
    const token = hex(crypto.getRandomValues(new Uint8Array(32)));
    const desafio = hex(crypto.getRandomValues(new Uint8Array(16)));
    const expira = agora + prazo;
    await db.prepare("DELETE FROM ion_galaxy_testes WHERE expira <= ? AND (concluido IS NULL OR concluido <= ?)")
      .bind(agora, limiteResultado).run();
    await db.prepare("INSERT INTO ion_galaxy_testes (id, token_hash, desafio, expira) VALUES (?, ?, ?, ?)")
      .bind(id, await hash(token), desafio, expira).run();
    return json({ id, token, expira }, 201);
  }

  if (!aparelho) {
    const row = await db.prepare("SELECT concluido, saida FROM ion_galaxy_testes WHERE id = ? AND (expira > ? OR concluido > ?)")
      .bind(id, agora, limiteResultado).first();
    if (!row) return json({ erro: "Teste vencido ou inexistente." }, 404);
    return json({ id, estado: row.concluido ? "completed" : "queued", saida: row.saida });
  }

  if (!tokenValido.test(token)) return json({ erro: "Credencial inválida." }, 401);
  const tokenHash = await hash(token);
  if (metodo === "GET") {
    const row = await db.prepare("SELECT desafio FROM ion_galaxy_testes WHERE id = ? AND token_hash = ? AND expira > ? AND concluido IS NULL")
      .bind(id, tokenHash, agora).first();
    return row ? json({ id, tarefa: "imprimir_desafio", desafio: row.desafio }) : json({ erro: "Teste indisponível." }, 404);
  }
  const saida = request.headers.get("X-Aion-Saida");
  if (!/^[0-9a-f]{32}$/.test(saida ?? "")) return json({ erro: "Saída inválida." }, 400);
  const row = await db.prepare(`UPDATE ion_galaxy_testes SET concluido = COALESCE(concluido, ?), saida = ?
    WHERE id = ? AND token_hash = ? AND expira > ? AND desafio = ? RETURNING id`)
    .bind(agora, saida, id, tokenHash, agora, saida).first();
  return row ? json({ id, estado: "completed" }) : json({ erro: "Teste indisponível ou resultado incorreto." }, 404);
}

export const clienteGalaxy = "import getpass\nimport json\nimport re\nimport subprocess\nimport sys\nimport urllib.parse\n\n\ndef main():\n    if len(sys.argv) != 3:\n        raise ValueError(\"Uso: python aion-galaxy.py URL_HTTPS ID_DO_TESTE\")\n    origem = urllib.parse.urlsplit(sys.argv[1])\n    tarefa = sys.argv[2]\n    if (origem.scheme != \"https\" or not origem.hostname or origem.username or origem.password\n            or origem.path not in (\"\", \"/\") or origem.query or origem.fragment\n            or not re.fullmatch(r\"[0-9a-f-]{36}\", tarefa)):\n        raise ValueError(\"Origem HTTPS ou ID inválido.\")\n    url = f\"https://{origem.netloc}/api/galaxy/teste/{tarefa}/aparelho\"\n    token = getpass.getpass(\"Código temporário do painel: \").strip()\n    if not re.fullmatch(r\"[0-9a-f]{64}\", token):\n        raise ValueError(\"Código temporário inválido.\")\n    headers = {\"Authorization\": f\"Bearer {token}\"}\n\n    def consultar(metodo, cabecalhos):\n        linhas = \"\".join(f\"{nome}: {valor}\\n\" for nome, valor in cabecalhos.items())\n        resposta = subprocess.run(\n            [\"curl\", \"-fsS\", \"--max-time\", \"20\", \"-X\", metodo, \"-H\", \"@-\", url],\n            input=linhas, text=True, capture_output=True, timeout=22,\n        )\n        if resposta.returncode:\n            raise ValueError(resposta.stderr.strip())\n        return json.loads(resposta.stdout)\n\n    pedido = consultar(\"GET\", headers)\n    desafio = pedido.get(\"desafio\", \"\")\n    if (pedido.get(\"id\") != tarefa or pedido.get(\"tarefa\") != \"imprimir_desafio\"\n            or not re.fullmatch(r\"[0-9a-f]{32}\", desafio)):\n        raise ValueError(\"O servidor não retornou a tarefa de teste esperada.\")\n    if input(\"Autoriza imprimir o desafio e devolver a saída ao AION? [s/N] \").strip().lower() != \"s\":\n        print(\"Teste cancelado no Galaxy.\")\n        return\n    resultado = subprocess.run(\n        [\"sh\", \"-c\", 'printf \"%s\\n\" \"$1\"', \"aion\", desafio],\n        text=True, capture_output=True, check=True, timeout=5,\n    ).stdout.rstrip(\"\\n\")\n    print(\"Saída do terminal:\", resultado)\n    resposta = consultar(\"POST\", {**headers, \"X-Aion-Saida\": resultado})\n    if resposta != {\"id\": tarefa, \"estado\": \"completed\"}:\n        raise ValueError(\"O Worker não confirmou a entrega.\")\n    print(\"Resultado entregue ao AION. ID:\", tarefa)\n\n\nif __name__ == \"__main__\":\n    try:\n        main()\n    except (OSError, ValueError, subprocess.SubprocessError) as erro:\n        sys.exit(f\"Falha no teste do Galaxy: {erro}\")\n";
