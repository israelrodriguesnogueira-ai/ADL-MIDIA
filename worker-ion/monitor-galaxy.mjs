const states = new Set(["MONITORING", "ERROR_ADB", "ERROR_OPENING", "ERROR_OCR_UNCERTAIN", "ERROR_CHROME_BACKGROUND", "ERROR_SCREEN_RATIO", "ERROR_SCREEN_TOOL", "ERROR_OCR_ASSET", "ERROR_OCR_TIMER", "ERROR_OCR_PRICE", "ERROR_OCR_MODE", "ERROR_NOT_DEMO", "STOPPED"]);
const duration = 10 * 60_000;

function hex(bytes) {
  return Array.from(bytes, value => value.toString(16).padStart(2, "0")).join("");
}

async function digest(token) {
  const bytes = new TextEncoder().encode(token);
  return hex(new Uint8Array(await crypto.subtle.digest("SHA-256", bytes)));
}

function json(body, status = 200) {
  return Response.json(body, { status, headers: { "Cache-Control": "no-store" } });
}

function normalizeMarket(value) {
  if (typeof value?.asset !== "string" || !/^[\p{L}\p{M}\p{N} .+&'()\/_-]{2,64}$/u.test(value.asset)
      || !/\p{L}/u.test(value.asset) || /\.{3}/.test(value.asset)
      || /^(?:blitz|digital|forex|opções|cfd|otc|demo|conta demo)$/iu.test(value.asset)
      || value.account_mode !== "DEMO" || !Number.isInteger(value.timer_sec)
      || value.timer_sec < 0 || value.timer_sec > 999
      || typeof value.confidence !== "number" || value.confidence < 0.85 || value.confidence > 1) return null;
  const { asset, timer_sec, confidence, account_mode } = value;
  const stake = typeof value.stake === "string" && /^[0-9]{1,8}(?:\.[0-9]{1,2})?$/.test(value.stake)
    ? value.stake : null;
  const price = typeof value.price === "string" && /^[0-9]{1,12}\.[0-9]{2,10}$/.test(value.price) && Number(value.price) > 0
    ? value.price : null;
  return { asset, timer_sec, confidence, account_mode, stake, price };
}

export async function monitorGalaxy(request, db, { id, sync, stop }) {
  if (!db) return json({ erro: "Banco indisponível." }, 503);
  if (request.method !== (id && !sync && !stop ? "GET" : "POST")) {
    return json({ erro: "Método indisponível." }, 405);
  }
  const token = sync ? request.headers.get("Authorization")?.match(/^Bearer ([a-f0-9]{64})$/)?.[1] : null;
  if (sync && !token) return json({ erro: "Código ausente." }, 401);

  await db.prepare(`CREATE TABLE IF NOT EXISTS ion_galaxy_monitor (
    id TEXT PRIMARY KEY, token_hash TEXT NOT NULL, expires INTEGER NOT NULL,
    state TEXT NOT NULL DEFAULT 'IDLE', seq INTEGER NOT NULL DEFAULT 0,
    reads INTEGER NOT NULL DEFAULT 0, market TEXT, updated INTEGER, stopped INTEGER
  )`).run();
  const now = Date.now();
  if (!id) {
    const id = crypto.randomUUID();
    const token = hex(crypto.getRandomValues(new Uint8Array(32)));
    const expires = now + duration;
    const state = new URL(request.url).searchParams.get("client") === "android" ? "OPENING" : "IDLE";
    await db.prepare("DELETE FROM ion_galaxy_monitor WHERE expires < ?").bind(now - 86400000).run();
    await db.prepare("INSERT INTO ion_galaxy_monitor (id, token_hash, expires, state) VALUES (?, ?, ?, ?)")
      .bind(id, await digest(token), expires, state).run();
    return json({ id, token, expires }, 201);
  }
  if (stop) {
    await db.prepare("UPDATE ion_galaxy_monitor SET stopped = ? WHERE id = ? AND stopped IS NULL").bind(now, id).run();
    return json({ id, stopped: true });
  }
  if (!sync) {
    const row = await db.prepare("SELECT expires, state, reads, market, updated, stopped FROM ion_galaxy_monitor WHERE id = ?")
      .bind(id).first();
    if (!row) return json({ erro: "Sessão inexistente." }, 404);
    return json({ ...row, market: row.market ? JSON.parse(row.market) : null });
  }

  const tokenHash = await digest(token);
  const row = await db.prepare("SELECT stopped, expires FROM ion_galaxy_monitor WHERE id = ? AND token_hash = ?")
    .bind(id, tokenHash).first();
  if (!row) return json({ erro: "Código inválido." }, 401);
  if (row.stopped || row.expires <= now) return json({ action: "STOP" });

  const reader = request.body?.getReader();
  if (!reader) return json({ erro: "Dados ausentes." }, 400);
  let raw = "";
  let size = 0;
  const decoder = new TextDecoder();
  for (;;) {
    const { done, value } = await reader.read();
    if (done) break;
    size += value.byteLength;
    if (size > 2048) {
      await reader.cancel();
      return json({ erro: "Telemetria acima do limite." }, 413);
    }
    raw += decoder.decode(value, { stream: true });
  }
  let payload;
  try { payload = JSON.parse(raw + decoder.decode()); }
  catch { return json({ erro: "JSON inválido." }, 400); }
  if (payload?.state === "IDLE") {
    const opened = await db.prepare(`UPDATE ion_galaxy_monitor SET state = 'OPENING', updated = ?
      WHERE id = ? AND state = 'IDLE' AND stopped IS NULL AND expires > ? RETURNING id`)
      .bind(now, id, now).first();
    return json({ action: opened ? "OPEN_BROWSER" : "STOP" });
  }

  const seq = payload?.seq;
  const state = payload?.state;
  if (!states.has(state) || !Number.isInteger(seq) || seq < 1 || seq > 121) {
    return json({ erro: "Estado ou sequência inválida." }, 400);
  }
  const market = state === "MONITORING" ? normalizeMarket(payload.market) : null;
  if (state === "MONITORING" && !market) return json({ erro: "Leitura inválida." }, 400);
  await db.prepare(`UPDATE ion_galaxy_monitor SET state = ?, seq = ?, reads = reads + ?, market = ?, updated = ?,
    stopped = CASE WHEN ? = 'STOPPED' THEN ? ELSE stopped END
    WHERE id = ? AND seq < ? AND stopped IS NULL AND expires > ? AND state <> 'IDLE'`)
    .bind(state, seq, market ? 1 : 0, market ? JSON.stringify(market) : null, now, state, now, id, seq, now).run();
  return json({ action: state === "STOPPED" ? "STOP" : "MONITOR" });
}

export async function authorizeAndroidMonitor(request, db, operation) {
  if (!db) return json({ erro: "Banco indisponível." }, 503);
  if (request.method !== "POST") return json({ erro: "Método indisponível." }, 405);
  const value = request.headers.get("X-Aion-Android") || "";
  if (!/^[0-9a-f]{64}$/.test(value)) return json({ erro: "Identificação inválida." }, 400);
  await db.prepare(`CREATE TABLE IF NOT EXISTS ion_android_approval (
    challenge TEXT PRIMARY KEY, session_id TEXT NOT NULL UNIQUE, expires INTEGER NOT NULL
  )`).run();
  const now = Date.now();
  if (operation === "approve") {
    await db.prepare("DELETE FROM ion_android_approval WHERE expires <= ?").bind(now).run();
    await db.prepare("INSERT OR IGNORE INTO ion_android_approval(challenge, session_id, expires) VALUES (?,?,?)")
      .bind(value, crypto.randomUUID(), now + 300000).run();
    return json({ approved: true });
  }
  const challenge = await digest(value);
  const approval = await db.prepare("SELECT session_id FROM ion_android_approval WHERE challenge = ? AND expires > ?")
    .bind(challenge, now).first();
  if (!approval) return json({ pending: true });
  await db.prepare(`CREATE TABLE IF NOT EXISTS ion_galaxy_monitor (
    id TEXT PRIMARY KEY, token_hash TEXT NOT NULL, expires INTEGER NOT NULL,
    state TEXT NOT NULL DEFAULT 'IDLE', seq INTEGER NOT NULL DEFAULT 0,
    reads INTEGER NOT NULL DEFAULT 0, market TEXT, updated INTEGER, stopped INTEGER
  )`).run();
  const token = await digest("aion-android-monitor:" + value);
  await db.prepare("INSERT OR IGNORE INTO ion_galaxy_monitor (id, token_hash, expires, state, updated) VALUES (?, ?, ?, 'OPENING', ?)")
    .bind(approval.session_id, await digest(token), now + duration, now).run();
  const session = await db.prepare("SELECT expires, stopped FROM ion_galaxy_monitor WHERE id = ?").bind(approval.session_id).first();
  if (!session || session.stopped || session.expires <= now) return json({ erro: "Sessão encerrada." }, 410);
  return json({ id: approval.session_id, token, expires: session.expires });
}

export async function galaxyDevice(request, db, operation) {
  if (!db) return json({ erro: "Banco indisponível." }, 503);
  if (request.method !== (operation === "status" ? "GET" : "POST")) {
    return json({ erro: "Método indisponível." }, 405);
  }
  await db.prepare(`CREATE TABLE IF NOT EXISTS ion_galaxy_monitor (
    id TEXT PRIMARY KEY, token_hash TEXT NOT NULL, expires INTEGER NOT NULL,
    state TEXT NOT NULL DEFAULT 'IDLE', seq INTEGER NOT NULL DEFAULT 0,
    reads INTEGER NOT NULL DEFAULT 0, market TEXT, updated INTEGER, stopped INTEGER
  )`).run();
  await db.prepare(`CREATE TABLE IF NOT EXISTS ion_galaxy_device (
    id INTEGER PRIMARY KEY CHECK (id = 1), token_hash TEXT NOT NULL, seen INTEGER
  )`).run();
  const now = Date.now();
  if (operation === "status") {
    const device = await db.prepare("SELECT seen FROM ion_galaxy_device WHERE id = 1").first();
    const session = await db.prepare("SELECT state, reads, market, updated, expires FROM ion_galaxy_monitor ORDER BY expires DESC LIMIT 1").first();
    return json({ registered: !!device, online: !!device?.seen && now - device.seen < 20000,
      session: session ? { ...session, market: session.market ? JSON.parse(session.market) : null } : null });

  }
  if (operation === "register") {
    const token = hex(crypto.getRandomValues(new Uint8Array(32)));
    await db.prepare("INSERT OR REPLACE INTO ion_galaxy_device (id, token_hash) VALUES (1, ?)").bind(await digest(token)).run();
    return json({ token }, 201);
  }
  const token = request.headers.get("Authorization")?.match(/^Bearer ([a-f0-9]{64})$/)?.[1];
  if (!token) return json({ erro: "Identificação ausente." }, 401);
  const hash = await digest(token);
  const device = await db.prepare("UPDATE ion_galaxy_device SET seen = ? WHERE id = 1 AND token_hash = ? RETURNING id")
    .bind(now, hash).first();
  if (!device) return json({ erro: "Identificação inválida." }, 401);
  if (operation === "heartbeat") return json({ online: true });
  const sessionToken = hex(crypto.getRandomValues(new Uint8Array(32)));
  const session = await db.prepare(`UPDATE ion_galaxy_monitor SET token_hash = ?, updated = ?, state = 'OPENING'
      WHERE id = (SELECT id FROM ion_galaxy_monitor WHERE state = 'IDLE' AND stopped IS NULL AND expires > ? ORDER BY expires DESC LIMIT 1)
        AND EXISTS (SELECT 1 FROM ion_galaxy_device WHERE id = 1 AND token_hash = ?)
      RETURNING id`).bind(await digest(sessionToken), now, now, hash).first();
  return json({ task: session ? { id: session.id, token: sessionToken } : null });
}

export const monitorGalaxyClient = "import argparse\nimport os\nimport threading\nimport sys\nimport tempfile\nimport unicodedata\nfrom xml.etree import ElementTree\nfrom pathlib import Path\nimport csv\nimport getpass\nimport io\nimport json\nimport re\nimport shutil\nimport socket\nimport subprocess\nimport time\nfrom urllib.parse import urlsplit\n\n\nTARGET = \"https://iqoption.com/\"\nFIELDS = (\"asset\", \"timer\", \"account_mode\")\nBOX = re.compile(r\"\\d+,\\d+,\\d+,\\d+\")\n\n\ndef run(args, data=None, timeout=12):\n    return subprocess.run(\n        args, input=data, capture_output=True, check=True, timeout=timeout,\n    ).stdout\n\n\ndef read_regions(path):\n    with open(path, encoding=\"utf-8\") as file:\n        regions = json.load(file)\n    if not isinstance(regions, dict):\n        raise ValueError(\"Calibração inválida.\")\n    reference = regions.pop(\"reference_size\", None)\n    if \"rois\" in regions:\n        regions = regions[\"rois\"]\n    if not isinstance(regions, dict):\n        raise ValueError(\"Recortes inválidos.\")\n    if reference is not None and (not isinstance(reference, list) or len(reference) != 2\n                                  or any(type(v) is not int or v <= 0 for v in reference)):\n        raise ValueError(\"Resolução de referência inválida.\")\n    if not set(FIELDS) <= set(regions) <= (set(FIELDS) | {'stake'}):\n        raise ValueError(\"Informe os recortes asset, timer e account_mode.\")\n    for name, box in regions.items():\n        if not isinstance(box, list) or not BOX.fullmatch(\",\".join(map(str, box))):\n            raise ValueError(f\"Recorte inválido: {name}.\")\n        x1, y1, x2, y2 = box\n        if x1 >= x2 or y1 >= y2:\n            raise ValueError(f\"Recorte invertido: {name}.\")\n    return regions, reference\n\n\ndef mdns_adb_candidates(discovery, local_ip):\n    candidates = []\n    for service in discovery.splitlines():\n        fields = service.split()\n        if len(fields) != 3 or fields[1].rstrip(\".\") != \"_adb-tls-connect._tcp\":\n            continue\n        address, _, port = fields[2].rpartition(\":\")\n        if not (address and port.isascii() and port.isdecimal() and 0 < int(port) <= 65535):\n            continue\n        candidates.append(f\"127.0.0.1:{port}\")\n        if address == local_ip:\n            candidates.append(fields[2])\n    return candidates\n\n\ndef adb_serial():\n    lines = run([\"adb\", \"devices\"]).decode().splitlines()\n    devices = [parts[0] for line in lines if len(parts := line.split()) == 2 and parts[1] == \"device\"]\n    if not devices:\n        candidates = []\n        try:\n            port = run([\"getprop\", \"service.adb.tls.port\"], timeout=3).decode().strip()\n            if port.isascii() and port.isdecimal() and 0 < int(port) <= 65535:\n                candidates.append(f\"127.0.0.1:{port}\")\n        except (OSError, subprocess.SubprocessError):\n            pass\n        local_ip = None\n        try:\n            with socket.socket(socket.AF_INET, socket.SOCK_DGRAM) as link:\n                link.connect((\"192.0.2.1\", 9))\n                local_ip = link.getsockname()[0]\n        except OSError:\n            pass\n        try:\n            discovery = run([\"adb\", \"mdns\", \"services\"], timeout=4).decode()\n            candidates.extend(mdns_adb_candidates(discovery, local_ip))\n        except (OSError, subprocess.SubprocessError):\n            pass\n        candidates.append(\"127.0.0.1:39139\")\n        if local_ip == \"192.168.15.3\":\n            candidates.append(f\"{local_ip}:39139\")\n        for serial in dict.fromkeys(candidates):\n            try:\n                run([\"adb\", \"connect\", serial], timeout=5)\n                if run([\"adb\", \"-s\", serial, \"get-state\"], timeout=5).strip() == b\"device\":\n                    return serial\n            except (OSError, subprocess.SubprocessError):\n                continue\n    if len(devices) != 1:\n        raise ValueError(\"Conecte exatamente um aparelho autorizado ao ADB.\")\n    return devices[0]\n\n\ndef valid_asset(name):\n    return (\n        2 <= len(name) <= 64\n        and any(unicodedata.category(char).startswith(\"L\") for char in name)\n        and not any(mark in name for mark in (\"…\", \"...\"))\n        and name.casefold() not in {\"blitz\", \"digital\", \"forex\", \"opções\", \"cfd\", \"otc\", \"demo\", \"conta demo\"}\n        and all(unicodedata.category(char)[0] in \"LMN\" or char in \" .+&'()/_-\" for char in name)\n    )\n\n\ndef recognize(image, size, box, digits=False, asset_row=False):\n    x1, y1, x2, y2 = box\n    if x2 > size[0] or y2 > size[1]:\n        raise ValueError(\"O recorte não cabe na tela atual.\")\n    geometry = f\"{x2 - x1}x{y2 - y1}+{x1}+{y1}\"\n    crop = run([\"magick\", \"-\", \"-crop\", geometry, \"+repage\", \"-colorspace\",\n                \"Gray\", \"-auto-level\", \"-filter\", \"Catrom\", \"-resize\", \"300%\", \"png:-\"], image)\n    args = [\"tesseract\", \"stdin\", \"stdout\", \"--psm\", \"11\" if digits or asset_row else \"7\"]\n    args.append(\"tsv\")\n    rows = csv.DictReader(io.StringIO(run(args, crop).decode()), delimiter=\"\\t\")\n    recognized = [row for row in rows if row[\"text\"].strip()]\n    if asset_row:\n        lines = {}\n        for row in recognized:\n            line_id = tuple(row[key] for key in (\"block_num\", \"par_num\", \"line_num\"))\n            lines.setdefault(line_id, []).append((row[\"text\"].strip(), float(row[\"conf\"])))\n        matches = []\n        for line in lines.values():\n            name = \" \".join(word for word, _ in line)\n            score = min(score for _, score in line)\n            if score >= 85 and valid_asset(name):\n                matches.append((name, score / 100))\n        if len(matches) != 1:\n            raise ValueError(\"Ativo ausente ou ambíguo na faixa de abas.\")\n        return matches[0]\n    words = [(row[\"text\"].strip(), float(row[\"conf\"])) for row in recognized]\n    if digits:\n        candidates = [row for row in recognized\n                      if re.fullmatch(r\"[0-9]{2}:[0-5][0-9]\", row[\"text\"].strip())\n                      and float(row[\"conf\"]) >= 85]\n        if len(candidates) != 1:\n            raise ValueError(\"Contador ausente ou ambíguo na faixa do gráfico.\")\n        row = candidates[0]\n        center_y = y1 + (int(row[\"top\"]) + int(row[\"height\"]) / 2) / 3\n        return row[\"text\"].strip(), float(row[\"conf\"]) / 100, center_y\n    if not words or min(score for _, score in words) < 85:\n        raise ValueError(\"Leitura OCR abaixo da confiança mínima.\")\n    return \" \".join(word for word, _ in words), min(score for _, score in words) / 100\n\n\nclass ScreenError(ValueError):\n    pass\n\n\ndef chrome_in_foreground(report):\n    return any(\n        \"com.android.chrome/\" in line\n        for line in report.splitlines()\n        if re.match(r\"\\s*(?:mResumedActivity|topResumedActivity|mCurrentFocus|mFocusedApp)\\s*[:=]\", line)\n    )\n\n\ndef selected_asset(adb, box, size):\n    result = run(adb + [\"exec-out\", \"uiautomator\", \"dump\", \"/dev/tty\"], timeout=8)\n    start = result.find(b\"<hierarchy\")\n    end = result.find(b\"</hierarchy>\", start)\n    if start == -1 or end == -1:\n        raise ValueError(\"O Android não retornou a hierarquia da tela.\")\n    root = ElementTree.fromstring(result[start:end + len(b\"</hierarchy>\")])\n    _, top, _, bottom = box\n    padding = round(size[1] * 0.025)\n    labels = set()\n    for node in root.iter(\"node\"):\n        if node.get(\"selected\") != \"true\" or node.get(\"package\") != \"com.android.chrome\":\n            continue\n        bounds = re.fullmatch(r\"\\[(\\d+),(\\d+)\\]\\[(\\d+),(\\d+)\\]\", node.get(\"bounds\", \"\"))\n        if not bounds:\n            continue\n        left, y1, right, y2 = map(int, bounds.groups())\n        if not (0 <= left < right <= size[0] and top - padding <= y1 < y2 <= bottom + padding):\n            continue\n        for child in node.iter(\"node\"):\n            for key in (\"text\", \"content-desc\"):\n                label = \" \".join(child.get(key, \"\").split())\n                if valid_asset(label):\n                    labels.add(label)\n    if len(labels) != 1:\n        raise ValueError(\"O Android não identificou uma única aba de ativo selecionada.\")\n    return labels.pop(), 1.0\n\n\ndef read_market(adb, regions, reference):\n    activity = run(adb + [\"shell\", \"dumpsys\", \"activity\", \"activities\"]).decode()\n    if not chrome_in_foreground(activity):\n        windows = run(adb + [\"shell\", \"dumpsys\", \"window\", \"windows\"]).decode()\n        if not chrome_in_foreground(windows):\n            raise ScreenError(\"ERROR_CHROME_BACKGROUND\")\n    raw = run(adb + [\"exec-out\", \"screencap\", \"-p\"])\n    return read_market_image(raw, regions, reference, adb)\n\n\ndef read_price_label(image, size, center_y):\n    width, height = size\n    radius = max(8, round(height * 0.009))\n    box = [round(width * 0.846), max(0, round(center_y) - radius),\n           round(width * 0.98), min(height, round(center_y) + radius)]\n    value, _ = recognize(image, size, box)\n    value = re.sub(r\"\\s+\", \"\", value)\n    if not re.fullmatch(r\"(?:[0-9]{1,12}|[0-9]{1,3}(?:,[0-9]{3})+)\\.[0-9]{2,10}\", value):\n        raise ValueError(\"Cotação não reconhecida.\")\n    price = value.replace(\",\", \"\")\n    if float(price) <= 0:\n        raise ValueError(\"Cotação inválida.\")\n    return price\n\n\ndef read_market_image(image, regions, reference=None, adb=None):\n    width, height = map(int, run([\"magick\", \"identify\", \"-format\", \"%w %h\", \"-\"], image).split())\n    size = (width, height)\n    if reference:\n        sx, sy = width / reference[0], height / reference[1]\n        if abs(sx / sy - 1) > 0.01:\n            raise ScreenError(\"ERROR_SCREEN_RATIO\")\n        regions = {\n            name: [round(x1 * sx), round(y1 * sy), round(x2 * sx), round(y2 * sy)]\n            for name, (x1, y1, x2, y2) in regions.items()\n        }\n    try:\n        x1, y1, _, y2 = regions[\"asset\"]\n        asset, a = recognize(image, size, [x1, y1, round(width * 0.95), y2], asset_row=True)\n    except ValueError as error:\n        if adb is None:\n            raise ScreenError(\"ERROR_OCR_ASSET\") from error\n        try:\n            asset, a = selected_asset(adb, regions[\"asset\"], size)\n        except (ValueError, OSError, subprocess.SubprocessError, ElementTree.ParseError) as fallback_error:\n            raise ScreenError(\"ERROR_OCR_ASSET\") from fallback_error\n    try:\n        timer, t, timer_y = recognize(image, size, regions[\"timer\"], digits=True)\n    except ValueError as error:\n        raise ScreenError(\"ERROR_OCR_TIMER\") from error\n    try:\n        mode, m = recognize(image, size, regions[\"account_mode\"])\n    except ValueError as error:\n        raise ScreenError(\"ERROR_OCR_MODE\") from error\n    symbol = asset.upper().replace(\" \", \"\")\n    if re.fullmatch(r\"[A-Z]{3}/[A-Z]{3}(?:\\(OTC\\))?\", symbol):\n        asset = symbol\n    minutes, seconds = map(int, timer.split(\":\"))\n    timer_sec = minutes * 60 + seconds\n    if timer_sec > 999:\n        raise ScreenError(\"ERROR_OCR_TIMER\")\n    if mode.upper() not in {\"DEMO\", \"DEMONSTRAÇÃO\", \"CONTA DEMO\", \"CONTA DE PRÁTICA\"}:\n        return {\"state\": \"ERROR_NOT_DEMO\", \"market\": None}\n    stake = None\n    if \"stake\" in regions:\n        try:\n            amount, _ = recognize(image, size, regions[\"stake\"])\n            if re.fullmatch(r\"[0-9]{1,8}(?:[.,][0-9]{1,2})?\", amount):\n                stake = amount.replace(\",\", \".\")\n        except (ValueError, OSError, subprocess.SubprocessError):\n            pass\n    price = None\n    try:\n        price = read_price_label(image, size, timer_y)\n    except (ValueError, OSError, subprocess.SubprocessError):\n        pass\n    return {\n        \"state\": \"MONITORING\",\n        \"market\": {\n            \"asset\": asset,\n            \"timer_sec\": timer_sec,\n            \"account_mode\": \"DEMO\",\n            \"confidence\": min(a, t, m),\n            \"stake\": stake,\n            \"price\": price,\n        },\n    }\n\n\ndef request(origin, task, token, payload):\n    headers = f\"Authorization: Bearer {token}\\nContent-Type: application/json\\n\"\n    endpoint = f\"{origin}/api/galaxy/monitor/{task}/sync\"\n    data = json.dumps(payload, separators=(\",\", \":\"))\n    result = subprocess.run(\n        [\"curl\", \"-sS\", \"--max-time\", \"10\", \"-w\", \"\\\\n%{http_code}\", \"-H\", \"@-\",\n         \"--data-binary\", data, endpoint],\n        input=headers.encode(), capture_output=True, timeout=12,\n    )\n    if result.returncode:\n        raise ValueError(f\"Falha de rede ao falar com o painel (curl {result.returncode}).\")\n    body, _, status = result.stdout.rpartition(b\"\\n\")\n    if not status.startswith(b\"2\"):\n        raise ValueError(f\"Painel retornou HTTP {status.decode(errors='replace')} ({payload.get('state')}).\")\n    return json.loads(body)\n\n\ndef monitor(args, session_token=None):\n    missing = [name for name in ('adb', 'curl', 'magick', 'tesseract') if not shutil.which(name)]\n    if missing:\n        raise ValueError('Ferramentas ausentes: ' + ', '.join(missing))\n    regions, reference = read_regions(args.regions)\n    host = urlsplit(args.origin)\n    if (host.scheme != \"https\" or not host.hostname or host.username or host.password\n            or host.path not in (\"\", \"/\") or host.query or host.fragment):\n        raise ValueError(\"Informe a origem HTTPS do AION.\")\n    if not re.fullmatch(r\"[0-9a-f-]{36}\", args.task):\n        raise ValueError(\"ID de tarefa inválido.\")\n    token = session_token or getpass.getpass(\"Código temporário do monitor: \").strip()\n    if not re.fullmatch(r\"[0-9a-f]{64}\", token):\n        raise ValueError(\"Código temporário inválido.\")\n    if session_token is None and input(\"Autoriza abrir a IQ Option e enviar leituras do modo demo ao painel? [s/N] \").lower() != \"s\":\n        return\n\n    origin = f\"https://{host.netloc}\"\n    if session_token is None:\n        command = request(origin, args.task, token, {\"state\": \"IDLE\"})\n        if command.get(\"action\") != \"OPEN_BROWSER\":\n            raise ValueError(\"O painel não retornou uma autorização de abertura.\")\n    try:\n        adb = [\"adb\", \"-s\", adb_serial()]\n    except (ValueError, OSError, subprocess.SubprocessError):\n        request(origin, args.task, token, {\"state\": \"ERROR_ADB\", \"seq\": 1})\n        raise\n    try:\n        run(adb + [\"shell\", \"am\", \"start\", \"-W\", \"-a\",\n                   \"android.intent.action.VIEW\", \"-d\", TARGET, \"-p\", \"com.android.chrome\"])\n    except (OSError, subprocess.SubprocessError):\n        request(origin, args.task, token, {\"state\": \"ERROR_OPENING\", \"seq\": 1})\n        raise\n    print(\"Chrome aberto. Aguardando a sala de demonstração no Galaxy.\")\n    print(\"Pressione Ctrl+C no Termux para encerrar o cliente.\")\n    next_focus_attempt = time.monotonic() + 4\n    for seq in range(1, 121):\n        time.sleep(1)\n        try:\n            connected = run(adb + [\"get-state\"]).strip() == b\"device\"\n        except (OSError, subprocess.SubprocessError):\n            connected = False\n        if not connected:\n            try:\n                adb = [\"adb\", \"-s\", adb_serial()]\n                connected = run(adb + [\"get-state\"]).strip() == b\"device\"\n            except (ValueError, OSError, subprocess.SubprocessError):\n                pass\n        if not connected:\n            telemetry = {\"state\": \"ERROR_ADB\"}\n        else:\n            try:\n                telemetry = read_market(adb, regions, reference)\n            except ScreenError as error:\n                telemetry = {\"state\": str(error)}\n                now = time.monotonic()\n                if str(error) == \"ERROR_CHROME_BACKGROUND\" and now >= next_focus_attempt:\n                    next_focus_attempt = now + 15\n                    try:\n                        run(adb + [\"shell\", \"am\", \"start\", \"-a\", \"android.intent.action.MAIN\",\n                                   \"-c\", \"android.intent.category.LAUNCHER\", \"-p\", \"com.android.chrome\"],\n                            timeout=6)\n                    except (OSError, subprocess.SubprocessError):\n                        telemetry = {\"state\": \"ERROR_OPENING\"}\n            except (OSError, subprocess.SubprocessError):\n                telemetry = {\"state\": \"ERROR_SCREEN_TOOL\"}\n            except ValueError:\n                telemetry = {\"state\": \"ERROR_OCR_UNCERTAIN\"}\n        telemetry[\"seq\"] = seq\n        for attempt in range(3):\n            try:\n                response = request(origin, args.task, token, telemetry)\n                break\n            except (OSError, ValueError, subprocess.SubprocessError):\n                if attempt == 2:\n                    raise\n                time.sleep(1)\n        if response.get(\"action\") == \"STOP\":\n            break\n    request(origin, args.task, token, {\"state\": \"STOPPED\", \"seq\": 121})\n\n\ndef resident(args):\n    origin = args.origin.rstrip(\"/\")\n    if origin != \"https://aion-galaxy-homologacao.israelrodriguesnogueira.workers.dev\":\n        raise ValueError(\"Endereço de homologação inválido.\")\n    read_regions(args.regions)\n    missing = [name for name in (\"adb\", \"curl\", \"magick\", \"tesseract\") if not shutil.which(name)]\n    if missing:\n        raise ValueError(\"Ferramentas ausentes: \" + \", \".join(missing))\n    key = Path.home() / \".aion-galaxy-demo-key\"\n    if not key.exists():\n        token = getpass.getpass(\"Chave do Galaxy gerada no painel: \").strip()\n        if not re.fullmatch(r\"[0-9a-f]{64}\", token):\n            raise ValueError(\"Chave inválida.\")\n        with os.fdopen(os.open(key, os.O_WRONLY | os.O_CREAT | os.O_EXCL, 0o600), \"w\") as file:\n            file.write(token)\n    token = key.read_text().strip()\n\n    def device_request(operation):\n        result = run(\n            [\"curl\", \"-fsS\", \"--max-time\", \"10\", \"-H\", \"@-\", \"-X\", \"POST\",\n             origin + \"/api/galaxy/device/\" + operation],\n            f\"Authorization: Bearer {token}\\n\".encode(),\n        )\n        return json.loads(result)\n\n    def heartbeat():\n        while True:\n            try:\n                device_request(\"heartbeat\")\n            except (OSError, ValueError, subprocess.SubprocessError):\n                pass\n            time.sleep(5)\n\n    threading.Thread(target=heartbeat, daemon=True).start()\n    print(\"Cliente demo ativo. Aguardando sessão do painel.\", flush=True)\n    next_update = time.monotonic() + 60\n    while True:\n        try:\n            if time.monotonic() >= next_update:\n                next_update = time.monotonic() + 60\n                source_path = Path(__file__).resolve()\n                source = run([\"curl\", \"-fsS\", \"--max-time\", \"10\",\n                              origin + \"/aion-monitor.py\"])\n                if source != source_path.read_bytes() and b\"def resident(args):\" in source:\n                    compile(source, str(source_path), \"exec\")\n                    with tempfile.NamedTemporaryFile(dir=source_path.parent, delete=False) as file:\n                        file.write(source)\n                    os.replace(file.name, source_path)\n                    os.execv(sys.executable, [sys.executable, str(source_path), *sys.argv[1:]])\n            adb_serial()\n            task = device_request(\"poll\")[\"task\"]\n            if task:\n                args.task = task[\"id\"]\n                monitor(args, task[\"token\"])\n        except (OSError, ValueError, subprocess.SubprocessError) as error:\n            print(f\"Cliente demo: {error}\", flush=True)\n        time.sleep(5)\n\n\ndef main():\n    parser = argparse.ArgumentParser()\n    parser.add_argument(\"origin\")\n    parser.add_argument(\"task\")\n    parser.add_argument(\"regions\")\n    parser.add_argument(\"--resident\", action=\"store_true\")\n    args = parser.parse_args()\n    try:\n        if args.resident:\n            resident(args)\n        else:\n            monitor(args)\n    except KeyboardInterrupt:\n        print(\"\\nMonitor interrompido no Galaxy.\")\n    except (ValueError, OSError, subprocess.SubprocessError) as error:\n        parser.exit(1, f\"Monitor interrompido: {error}\\n\")\n\n\nif __name__ == \"__main__\":\n    main()\n";
