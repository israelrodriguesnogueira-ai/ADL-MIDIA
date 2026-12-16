"""Diagnóstico visual da IQ Option, com tentativa de operação por opção explícita."""
import argparse
import json
import re
import struct
import time
from collections import Counter, deque
from concurrent.futures import ThreadPoolExecutor
from contextlib import nullcontext
from xml.etree.ElementTree import ParseError, fromstring
from uuid import uuid4
from datetime import datetime, timedelta
from decimal import Decimal
import shutil
import subprocess
from pathlib import Path
from statistics import median

LARGURA, ALTURA = 1000, 450
INTERVALO_PONTA_AUSENTE_S = 12
TOLERANCIA_REFERENCIAS_PX = 16


class PontaVerdeAusente(ValueError):
    pass


def executar(comando, dados=None, timeout=12):
    return subprocess.run(comando, input=dados, capture_output=True,
                          check=True, timeout=timeout).stdout


def renderizar(captura):
    magick = shutil.which("magick")
    if not magick:
        raise ValueError("O comando magick é necessário.")
    if len(captura) < 33 or not captura.startswith(b"\x89PNG\r\n\x1a\n\x00\x00\x00\rIHDR"):
        raise ValueError("A captura precisa ser um PNG válido.")
    largura, altura = struct.unpack(">II", captura[16:24])
    if largura >= altura:
        raise ValueError("Mantenha o Galaxy em retrato, como nas capturas do teste.")
    rgb = executar(
        [magick, "png:-", "-rotate", "-90", "-resize", f"{LARGURA}x{ALTURA}!",
         "-alpha", "off", "-colorspace", "sRGB", "-depth", "8", "rgb:-"],
        captura,
    )
    if len(rgb) != LARGURA * ALTURA * 3:
        raise ValueError("A captura não contém um quadro RGB válido.")
    return rgb


def ponta_verde(rgb):
    candidatos = []
    for y in range(130, 368):
        for x in range(310, 790):
            i = (y * LARGURA + x) * 3
            r, g, b = rgb[i:i + 3]
            if g >= 125 and g - max(r, b) >= 38:
                candidatos.append((g - max(r, b), x, y))
    if len(candidatos) < 3:
        raise PontaVerdeAusente("Ponta verde do traçado não identificada.")
    _, x, y = max(candidatos)
    if any(abs(xx - x) > 15 or abs(yy - y) > 15 for _, xx, yy in candidatos):
        raise ValueError("Mais de uma ponta verde possível.")
    return x, y


def seguir_linha(rgb, ponta):
    fim_x, fim_y = ponta
    inicio_x = max(220, fim_x - 250)
    ymin, ymax = 127, 385
    if fim_x - inicio_x < 85:
        raise ValueError("Trecho útil de gráfico curto.")
    branco = [min(rgb[i:i + 3]) for i in range(0, len(rgb), 3)]

    def contraste(x, y):
        i = y * LARGURA + x
        fundo = (branco[i - 3 * LARGURA] + branco[i + 3 * LARGURA]) / 2
        return branco[i] - fundo

    cursor_x = fim_x - 5
    anterior = {y: -3 * abs(fim_y - y)
                for y in range(max(ymin, fim_y - 16), min(ymax, fim_y + 17))}
    caminhos = []
    for x in range(cursor_x, inicio_x - 1, -1):
        atual, pais = {}, {}
        for y in range(max(ymin, min(anterior) - 6), min(ymax, max(anterior) + 7)):
            candidatos = ((anterior[k] - 4 * abs(k - y), k)
                          for k in range(y - 6, y + 7) if k in anterior)
            nota, pai = max(candidatos)
            atual[y] = nota + min(70, max(-12, contraste(x, y)))
            pais[y] = pai
        anterior = atual
        caminhos.append(pais)
    y = max(anterior, key=anterior.get)
    pontos = []
    for x, pais in zip(range(inicio_x, cursor_x + 1), reversed(caminhos)):
        pontos.append((x, y))
        y = pais[y]
    cobertura = sum(contraste(x, y) >= 10 for x, y in pontos) / len(pontos)
    if cobertura < 0.72:
        raise ValueError(f"Traçado sem continuidade suficiente ({cobertura:.0%}).")
    return pontos, cobertura


def julgar_tracado(pontos):
    """Compara a direção e os extremos visíveis com a oscilação local em pixels."""
    if len(pontos) < 85:
        return {"estado": "SEM_PADRAO", "motivo": "Trecho visível curto."}
    # A última coluna válida fica antes do ponto verde, para evitar o brilho.
    pontos = pontos[-125:]
    grupos = [pontos[i:i + 5] for i in range(0, len(pontos), 5)]
    alturas = [-median(y for _, y in grupo) for grupo in grupos]
    variacoes = [abs(b - a) for a, b in zip(alturas, alturas[1:])]
    ruido = max(2.0, 2.0 * median(variacoes))
    candidatos = []
    for sentido, fator in (("SUBIDA", 1), ("DESCIDA", -1)):
        curva = [fator * y for y in alturas]
        fim = curva[-1]
        for pico in range(3, len(curva) - 3):
            if curva[pico] < max(curva[pico - 2:pico + 3]):
                continue
            inicio = min(range(pico), key=curva.__getitem__)
            vale = min(range(pico + 1, len(curva) - 1), key=curva.__getitem__)
            impulso = curva[pico] - curva[inicio]
            recuo = curva[pico] - curva[vale]
            retomada = fim - curva[vale]
            if impulso < 2 * ruido or recuo < ruido or retomada < ruido:
                continue
            if curva[vale] <= curva[inicio] or fim < curva[pico] - ruido:
                continue
            if min(curva[-2:]) <= curva[vale] or any(v > curva[pico] + ruido for v in curva[pico + 1:vale]):
                continue
            candidatos.append((sentido, pico, vale))
    sentidos = {sentido for sentido, _, _ in candidatos}
    if len(sentidos) != 1:
        return {"estado": "SEM_PADRAO", "ruido_px": ruido,
                "motivo": "Impulso, recuo e retomada sem direção única no traçado."}
    sentido, pico, vale = max(candidatos, key=lambda item: (item[2], item[1]))
    return {"estado": "PADRAO_VISUAL", "sentido": sentido, "ruido_px": ruido,
            "referencias_px": [grupos[pico][-1], grupos[vale][-1]]}


def diagnosticar(captura, incluir_pontos=False):
    rgb = renderizar(captura)
    ponta = ponta_verde(rgb)
    pontos, cobertura = seguir_linha(rgb, ponta)
    alturas = [y for _, y in pontos]
    resultado = {
        "estado": "TRACADO_EXTRAIDO",
        "ponta_px": ponta,
        "amplitude_vertical_px": max(alturas) - min(alturas),
        "variacao_mediana_por_coluna_px": median(abs(a - b) for a, b in zip(alturas, alturas[1:])),
        "cobertura_contraste": round(cobertura, 3),
        "julgamento": julgar_tracado(pontos),
    }
    if incluir_pontos:
        resultado["pontos_px"] = pontos
    return resultado


def dispositivo_adb(serial):
    linhas = executar(["adb", "devices"]).decode(errors="replace").splitlines()
    conectados = [p[0] for linha in linhas if len(p := linha.split()) >= 2 and p[1] == "device"]
    if serial is not None:
        if serial not in conectados:
            raise ValueError("O Galaxy selecionado não está conectado ao ADB.")
        return serial
    if len(conectados) != 1:
        raise ValueError("Conecte somente um Galaxy ao ADB ou indique --serial.")
    return conectados[0]


class ChromeForaDeFoco(ValueError):
    pass


class PainelIlegivel(ValueError):
    def __init__(self, campos):
        self.campos = campos
        super().__init__("Campos indisponíveis no gráfico: " + ", ".join(campos))


def checar_chrome(adb):
    saida = executar(adb + ["shell", "dumpsys", "window"], timeout=4).decode(errors="replace")
    foco = re.search(r"mCurrentFocus\s*=\s*Window\{[^\n]*?\bu\d+ ([\w.]+)/", saida)
    if foco is None:
        saida = executar(adb + ["shell", "dumpsys", "activity", "activities"],
                         timeout=4).decode(errors="replace")
        foco = re.search(r"^\s*(?:topResumedActivity|mResumedActivity|ResumedActivity)\s*[:=]"
                         r"[^\n]*?\bu\d+ ([\w.]+)/", saida, re.MULTILINE)
    if foco is None or foco.group(1) != "com.android.chrome":
        pacote = foco.group(1) if foco else "indeterminado"
        raise ChromeForaDeFoco(f"Chrome fora do primeiro plano. Aplicativo detectado: {pacote}.")


def ler_painel_normalizado(tela, paisagem, leitor):
    leitura = leitor.leitura(tela, {}, paisagem)
    faltam = list(leitura.get("faltam", ()))
    for campo in ("ativo", "valor", "expiracao", "botoes"):
        if not leitura.get(campo) and campo not in faltam:
            faltam.append(campo)
    contador = leitura.get("contador_segundos")
    if type(contador) is not int or not 0 <= contador <= 60:
        faltam.append("contador_segundos")
    if faltam or leitura.get("estado") != "LEITURA_OK":
        raise PainelIlegivel(faltam or ["painel"])
    return leitura


def ler_painel_demo(captura, leitor):
    tela, paisagem = leitor.normalizar(captura)
    return ler_painel_normalizado(tela, paisagem, leitor)


def sequencia_coerente(anterior, atual):
    instante, painel, _ = atual
    antes, outro_painel, _ = anterior
    tempo = instante - antes
    queda = outro_painel["contador_segundos"] - painel["contador_segundos"]
    return (
        painel["ativo"] == outro_painel["ativo"]
        and painel["expiracao"] == outro_painel["expiracao"]
        and 0 < tempo <= 20
        and queda > 0
        and abs(tempo - queda) <= 3
    )


def candidato_demo(janela, minimo_quadros=5):
    if len(janela) < minimo_quadros:
        return None
    antes, atual = (item[2] for item in list(janela)[-2:])
    if (antes["estado"] != "PADRAO_VISUAL" or atual["estado"] != "PADRAO_VISUAL"
            or antes["sentido"] != atual["sentido"]):
        return None
    return {"SUBIDA": "ACIMA", "DESCIDA": "ABAIXO"}.get(atual["sentido"])


def checagem_demo(adb, leitor, executor, perfil, ordem, ultima, capturar=None):
    # Confirma a conta no painel de acessibilidade e a janela numa captura nova.
    capturar = capturar or (lambda: executar(adb + ["exec-out", "screencap", "-p"], timeout=8))
    serial = adb[2]
    checar_chrome(adb)
    inicio = time.monotonic()
    captura = capturar()
    painel = ler_painel_demo(captura, leitor)
    visual = diagnosticar(captura)["julgamento"]
    esperado = {"ACIMA": "SUBIDA", "ABAIXO": "DESCIDA"}[ordem["direcao"]]
    if (not sequencia_coerente(ultima, (inicio, painel, visual))
            or painel["ativo"].strip().casefold() != ordem["ativo"].strip().casefold()
            or not executor.mesmo_valor(ordem["valor"], painel["valor"])
            or visual.get("estado") != "PADRAO_VISUAL" or visual.get("sentido") != esperado):
        raise ValueError("A captura final não manteve o ativo, o vencimento, o valor e a direção.")
    arvore = executor.ler_tela(serial)
    x, y = executor.validar_tela(arvore, perfil, ordem)
    anteriores = {recibo["id"] for recibo in executor.recibos(arvore, perfil)}
    checar_chrome(adb)
    agora = time.monotonic()
    saldo = min(painel["contador_segundos"] - (agora - inicio),
                ultima[1]["contador_segundos"] - (agora - ultima[0]))
    if saldo < 12:
        raise ValueError(f"Janela descartada: somente {saldo:.1f}s úteis.")
    return x, y, anteriores, saldo


def saldo_no_topo(tela, leitor):
    return leitor.moeda(leitor.texto(tela, (1015, 35, 174, 36)))


def saldo_pratica_visivel(tela, leitor, saldo):
    if not saldo.startswith("$"):
        return False
    rgb = leitor.imagem(tela, "-crop", "174x36+1015+35", "+repage",
                        "-alpha", "off", "-depth", "8", "rgb:-")
    if len(rgb) != 174 * 36 * 3:
        return False
    pixels = tuple(zip(rgb[::3], rgb[1::3], rgb[2::3]))
    laranja = sum(r >= 160 and 65 <= g <= 190 and r - g >= 35 and g - b >= 25
                  for r, g, b in pixels)
    verde = sum(g >= 115 and g - r >= 35 and g - b >= 35 for r, g, b in pixels)
    return laranja >= 150 and verde < 30


def confirmar_demo_na_tela(tela, leitor):
    aviso = ler_aviso_de_conta(tela, leitor)
    if aviso == "REAL":
        return None, "AVISO_CONTA_REAL"
    saldo = saldo_no_topo(tela, leitor)
    if saldo.startswith("R$"):
        return None, "SALDO_EM_REAIS"
    if aviso == "DEMO":
        return (saldo, "AVISO_DEMONSTRACAO") if saldo.startswith("$") else (None, "SALDO_ILEGIVEL")
    if saldo_pratica_visivel(tela, leitor, saldo):
        return saldo, "SALDO_LARANJA_EM_DOLARES"
    saldos = leitor.contas(tela)
    if set(saldos) != {"REAL", "DEMO"}:
        return None, "SELETOR_NAO_RECONHECIDO"
    if not saldo:
        return None, "SALDO_ILEGIVEL"
    if saldo.startswith("$") and saldo == saldos["DEMO"] and saldo != saldos["REAL"]:
        return saldo, "SELETOR"
    return None, "CONTA_ATIVA_DIFERENTE_OU_AMBIGUA"


def aguardar_seletor_demo(adb, leitor, emitir):
    fim = time.monotonic() + 90
    estados = Counter()
    anterior = None
    saldo_visual_anterior = None
    while time.monotonic() < fim:
        try:
            checar_chrome(adb)
            captura = executar(adb + ["exec-out", "screencap", "-p"], timeout=8)
            checar_chrome(adb)
            tela, paisagem = leitor.normalizar(captura)
            saldo, estado = ((None, "ORIENTACAO_DIFERENTE") if paisagem
                              else confirmar_demo_na_tela(tela, leitor))
        except ChromeForaDeFoco:
            saldo, estado = None, "CHROME_FORA_DE_FOCO"
        except (ValueError, OSError, subprocess.SubprocessError):
            saldo, estado = None, "CAPTURA_OU_OCR_FALHOU"
        if saldo:
            if estado != "SALDO_LARANJA_EM_DOLARES" or saldo == saldo_visual_anterior:
                return saldo, estado
            saldo_visual_anterior = saldo
            estado = "REPETINDO_LEITURA_DO_SALDO"
        else:
            saldo_visual_anterior = None
        estados[estado] += 1
        if estado != anterior:
            emitir("AGUARDANDO_CONTA_DE_PRATICA", motivo=estado)
            anterior = estado
        time.sleep(1)
    emitir("CONTA_DE_PRATICA_INCONCLUSIVA", motivos=dict(estados))
    raise ValueError("Conta de prática não confirmada em 90 segundos.")


def coordenada_retrato(area, captura):
    largura, altura = struct.unpack(">II", captura[16:24])
    if not 0 < largura < altura:
        raise ValueError("Orientação diferente da calibrada para o toque.")
    x, y, w, h = area
    px = max(0, min(largura - 1, largura - 1 - round((y + h / 2) * largura / 691)))
    py = max(0, min(altura - 1, round((x + w / 2) * altura / 1536)))
    return px, py


def checagem_visual(adb, leitor, executor, ordem, ultima, saldo_demo, saldo_variavel=False,
                    inicio_sinal=None):
    checar_chrome(adb)
    inicio = time.monotonic()
    hora_captura = datetime.now().astimezone()
    captura = executar(adb + ["exec-out", "screencap", "-p"], timeout=8)
    tela, paisagem = leitor.normalizar(captura)
    if saldo_demo is not None:
        atual = "" if paisagem else saldo_no_topo(tela, leitor)
        pratica = (saldo_variavel or atual == saldo_demo) and saldo_pratica_visivel(tela, leitor, atual)
        if not pratica:
            raise ValueError("A conta de prática da rodada não está confirmada na captura final.")
    with ThreadPoolExecutor(max_workers=3) as tarefas:
        tracado = tarefas.submit(diagnosticar, captura)
        painel = tarefas.submit(ler_painel_normalizado, tela, paisagem, leitor)
        cotacao = None
        if saldo_demo is not None:
            cotacao = tarefas.submit(ler_cotacao_normalizada, tela, executar)
        painel = painel.result()
        visual = tracado.result()["julgamento"]
    esperado = {"ACIMA": "SUBIDA", "ABAIXO": "DESCIDA"}[ordem["direcao"]]
    if painel["ativo"].strip().casefold() != ordem["ativo"].strip().casefold():
        raise ValueError("O ativo visível mudou antes do toque.")
    if not executor.mesmo_valor(ordem["valor"], painel["valor"]):
        raise ValueError("O valor visível difere do valor configurado.")
    if visual.get("estado") != "PADRAO_VISUAL" or visual.get("sentido") != esperado:
        raise ValueError("A direção do sinal deixou de ser confirmada na captura final.")
    if inicio_sinal is None:
        if not sequencia_coerente(ultima, (inicio, painel, visual)):
            raise ValueError("O vencimento ou a sequência do contador mudou.")
        area = localizar_botoes_visuais(tela, leitor)[ordem["direcao"]]
    else:
        if painel["contador_segundos"] + inicio - inicio_sinal > 62:
            raise ValueError("O sinal pode ter começado na janela anterior.")
        areas = []
        for _, _, _, acima, abaixo, _ in leitor.PAINEIS[False]:
            if ("ACIMA" in leitor.texto(tela, acima, paisagem=True)
                    and "ABAIXO" in leitor.texto(tela, abaixo, paisagem=True)):
                areas.append(acima if ordem["direcao"] == "ACIMA" else abaixo)
        if len(areas) != 1:
            raise ValueError("Posição dos botões Acima e Abaixo inconclusiva.")
        area = areas[0]
    x, y = coordenada_retrato(area, captura)
    preco = cotacao.result() if cotacao is not None else None
    checar_chrome(adb)
    if saldo_variavel:
        atual = executar(adb + ["exec-out", "screencap", "-p"], timeout=5)
        tela_atual, paisagem_atual = leitor.normalizar(atual)
        if paisagem_atual or not saldo_pratica_visivel(tela_atual, leitor, saldo_no_topo(tela_atual, leitor)):
            raise ValueError("Conta de prática não confirmada imediatamente antes do toque.")
        checar_chrome(adb)
    agora = time.monotonic()
    saldo = painel["contador_segundos"] - (agora - inicio)
    if inicio_sinal is None:
        saldo = min(saldo, ultima[1]["contador_segundos"] - (agora - ultima[0]))
    if saldo < 12:
        raise ValueError(f"Janela descartada: somente {saldo:.1f}s úteis.")
    return (x, y, saldo), (tela, painel, hora_captura), (visual, preco)


def preparar_demo(args):
    if not (args.ensaio_demo or args.executar_uma_demo or args.executar_demo_visual
            or args.executar_visual or args.medir_desfecho):
        return None
    try:
        import aion_leitor_v6 as leitor
        import aion_visual as executor
    except ImportError as erro:
        raise ValueError("O executor precisa de aion_leitor_v6.py e aion_visual.py na mesma pasta.") from erro
    if not args.medir_desfecho or args.valor is not None:
        executor.dinheiro(args.valor)
    if args.executar_demo_visual or args.executar_visual or args.medir_desfecho:
        return leitor, executor, None
    try:
        perfil = executor.ler_perfil()
    except ValueError as erro:
        raise ValueError(f"{erro} Use --inspecionar-demo para identificar os campos da tela.") from erro
    if perfil["pacote"] != "com.android.chrome":
        raise ValueError("O perfil demo precisa corresponder ao Chrome.")
    return leitor, executor, perfil


class SequenciasVisuais:
    def __init__(self, emitir):
        self.emitir = emitir
        self.contagem = Counter()
        self.sequencia = None
        self.ponta_ausente = 0
        self.instante_anterior = None
        self.referencias_anteriores = None

    def perder_ponta(self, instante):
        if self.sequencia is not None:
            if instante - self.instante_anterior > INTERVALO_PONTA_AUSENTE_S:
                self.fechar()
            else:
                self.ponta_ausente += 1

    def observar(self, julgamento, hora, instante):
        sentido = julgamento.get("sentido") if julgamento.get("estado") == "PADRAO_VISUAL" else None
        if self.sequencia is not None and self.sequencia["sentido"] != sentido:
            self.fechar()
        if sentido is None:
            return
        referencias = julgamento.get("referencias_px")
        if self.ponta_ausente:
            anteriores = self.referencias_anteriores
            continua = (
                instante - self.instante_anterior <= INTERVALO_PONTA_AUSENTE_S
                and anteriores and referencias and len(anteriores) == len(referencias) == 2
                and all(max(abs(px - x), abs(py - y)) <= TOLERANCIA_REFERENCIAS_PX
                        for (px, py), (x, y) in zip(anteriores, referencias))
            )
            if continua:
                self.sequencia["quadros_sem_ponta_entre_leituras"] += self.ponta_ausente
                self.ponta_ausente = 0
            else:
                self.fechar()
        if self.sequencia is None:
            self.sequencia = {"sentido": sentido, "primeiro_quadro": hora, "quadros": 0,
                              "quadros_sem_ponta_entre_leituras": 0}
        self.sequencia["ultimo_quadro"] = hora
        self.sequencia["quadros"] += 1
        self.instante_anterior = instante
        self.referencias_anteriores = referencias

    def fechar(self):
        if self.sequencia is not None:
            self.contagem[self.sequencia["sentido"]] += 1
            self.emitir("CANDIDATO_VISUAL", **self.sequencia)
            self.sequencia = None
            self.ponta_ausente = 0


def ler_faixa_cotacao(base, rodar, faixa_x, recorte_x):
    leituras = {0: set(), 9: set()}
    pixels = rodar(
        ["magick", "-", "-crop", f"65x420+{faixa_x}+115", "+repage",
         "-colorspace", "Gray", "-depth", "8", "gray:-"], base)
    faixas = []
    for y in range(420):
        if sum(p >= 185 for p in pixels[65*y:65*(y+1)]) < 44:
            continue
        if not faixas or y - faixas[-1][-1] > 14:
            faixas.append([])
        faixas[-1].append(y)
    for faixa in faixas:
        altura = faixa[-1] - faixa[0] + 5
        if len(faixa) < 12 or not 24 <= altura <= 37:
            continue
        topo = faixa[0] + 113
        for margem, deslocamento in ((0, 0), (9, 2)):
            resultados = []
            for x, largura in ((recorte_x, 105), (recorte_x - 3, 110)):
                recorte = rodar(
                    ["magick", "-", "-crop", f"{largura}x{altura - margem}+{x}+{topo + deslocamento}",
                     "+repage", "-resize", "400%", "-colorspace", "Gray",
                     "-auto-level", "png:-"], base)
                preco = rodar(
                    ["env", "OMP_THREAD_LIMIT=1", "tesseract", "stdin", "stdout", "--psm", "7", "-c",
                     "tessedit_char_whitelist=0123456789."], recorte).decode().strip()
                if not re.fullmatch(r"[0-9]{1,8}[.][0-9]{2,8}", preco):
                    break
                resultados.append(preco)
            if len(resultados) == 2 and resultados[0] == resultados[1]:
                leituras[margem].add(resultados[0])
                break
    return leituras


def ler_cotacao_normalizada(base, rodar):
    leituras = {0: set(), 9: set()}
    with ThreadPoolExecutor(max_workers=2) as tarefas:
        faixas = [
            tarefas.submit(ler_faixa_cotacao, base, rodar, faixa_x, recorte_x)
            for faixa_x, recorte_x in ((1195, 1158), (1227, 1190))
        ]
        for tarefa in faixas:
            resultado = tarefa.result()
            for margem in leituras:
                leituras[margem].update(resultado[margem])
    leituras = leituras[0] or leituras[9]
    if len(leituras) != 1:
        raise ValueError(f"Etiqueta sem leitura única: {sorted(leituras)!r}.")
    return leituras.pop()


def vencimento_capturado(expiracao, hora_captura):
    hora, minuto = map(int, expiracao.split(":"))
    vencimento = hora_captura.replace(hour=hora, minute=minuto, second=0, microsecond=0)
    if vencimento <= hora_captura:
        vencimento += timedelta(days=1)
    segundos = (vencimento - hora_captura).total_seconds()
    if not 0 < segundos <= 120:
        raise ValueError("Vencimento fora dos próximos 120 segundos no relógio do Galaxy.")
    return vencimento


def medir_desfecho(adb, leitor, referencia, direcao, emitir):
    tela, painel, hora_captura = referencia
    ativo_esperado = painel["ativo"]
    sentido = {"ACIMA": "SUBIDA", "ABAIXO": "DESCIDA"}[direcao]
    vencimento = vencimento_capturado(painel["expiracao"], hora_captura)
    entrada = ler_cotacao_normalizada(tela, executar)
    if datetime.now().astimezone() >= vencimento:
        raise ValueError("A leitura da cotação inicial terminou após o vencimento.")
    emitir("SINAL_EM_OBSERVACAO", ativo=ativo_esperado, sentido=sentido, cotacao_inicial=entrada,
           hora_captura=hora_captura.isoformat(timespec="milliseconds"),
           vencimento=vencimento.isoformat(timespec="seconds"))
    observar_cotacao_final(adb, leitor, ativo_esperado, sentido, entrada, vencimento, emitir)


def observar_cotacao_final(adb, leitor, ativo_esperado, sentido, entrada, vencimento,
                         emitir, **identificacao):
    limite = vencimento + timedelta(seconds=5)
    while (espera := (vencimento - datetime.now().astimezone()).total_seconds()) > 0:
        time.sleep(min(espera, 5))
    motivo = "Captura fora da janela de cinco segundos após o vencimento."
    while datetime.now().astimezone() <= limite:
        try:
            checar_chrome(adb)
            captura_final = executar(adb + ["exec-out", "screencap", "-p"], timeout=5)
            hora_final = datetime.now().astimezone()
            if hora_final > limite:
                break
            checar_chrome(adb)
            tela_final, paisagem = leitor.normalizar(captura_final)
            if paisagem or leitor.aba(tela_final) != ativo_esperado:
                motivo = "O ativo de entrada não foi confirmado na captura final."
                break
            saida = ler_cotacao_normalizada(tela_final, executar)
            if len(saida.partition(".")[2]) != len(entrada.partition(".")[2]):
                raise ValueError("A precisão decimal mudou entre as duas leituras de cotação.")
            diferenca = Decimal(saida) - Decimal(entrada)
            estado = "EMPATE" if not diferenca else (
                "DIRECAO_CONFIRMADA" if (diferenca > 0) == (sentido == "SUBIDA") else "DIRECAO_CONTRARIA"
            )
            emitir("DESFECHO_OBSERVADO", **identificacao, ativo=ativo_esperado, sentido=sentido, estado=estado,
                   cotacao_inicial=entrada, cotacao_final=saida,
                   segundos_apos_vencimento=round((hora_final - vencimento).total_seconds(), 3))
            return estado
        except (ValueError, OSError, subprocess.SubprocessError) as erro:
            motivo = str(erro)
            time.sleep(0.2)
    emitir("DESFECHO_INCONCLUSIVO", **identificacao, ativo=ativo_esperado, motivo=motivo)
    return "INCONCLUSIVO"


def acompanhar(args):
    adb = ["adb", "-s", dispositivo_adb(args.serial)]
    contagem = Counter()
    janela = deque(maxlen=5)
    demo = preparar_demo(args)
    modo_visual = args.executar_demo_visual or args.executar_visual or args.medir_desfecho
    minimo_quadros = 3 if modo_visual else 5
    evento_toque = "TOQUE_VISUAL" if args.executar_visual else "TOQUE_DEMO"
    trava = demo[1].trava() if demo and not args.medir_desfecho else nullcontext()
    paralela = modo_visual and not args.executar_demo_visual
    analise_paralela = ThreadPoolExecutor(max_workers=1) if paralela else nullcontext()
    campos_indisponiveis = Counter()
    paineis_legiveis = 0
    lote_pratica = args.executar_demo_visual and args.tentativas > 1
    tentativas = 0
    toques_enviados = 0
    desfechos = Counter()
    with trava, analise_paralela as analise, args.registro.open("a", encoding="utf-8") as registro:
        def emitir(evento, **dados):
            dado = {"hora": datetime.now().astimezone().isoformat(timespec="seconds"),
                    "evento": evento, **dados}
            linha = json.dumps(dado, ensure_ascii=False)
            print(linha, flush=True)
            print(linha, file=registro, flush=True)
            return dado["hora"]

        sequencias = SequenciasVisuais(emitir) if demo is None or args.medir_desfecho else None
        emitir("INICIO_LEITURA_VISUAL", duracao_s=args.segundos)
        try:
            if args.abrir_chrome:
                executar(adb + ["shell", "am", "start", "-a", "android.intent.action.MAIN",
                                "-c", "android.intent.category.LAUNCHER", "-p", "com.android.chrome"])
            saldo_demo = None
            if args.executar_demo_visual:
                print("Deixe o gráfico aberto na conta de prática. Vou conferir o saldo no Chrome.", flush=True)
                saldo_demo, origem = aguardar_seletor_demo(adb, demo[0], emitir)
                emitir("CONTA_DE_PRATICA_CONFERIDA", origem=origem)
                print("Se o seletor estiver aberto, feche-o e mantenha o gráfico visível.", flush=True)
            fim = time.monotonic() + args.segundos
            while time.monotonic() < fim:
                inicio = time.monotonic()
                try:
                    checar_chrome(adb)
                    momento_captura = time.monotonic()
                    captura = executar(adb + ["exec-out", "screencap", "-p"], timeout=8)
                    checar_chrome(adb)
                    painel = None
                    erro_painel = None
                    if analise is not None:
                        tracado = analise.submit(diagnosticar, captura)
                        try:
                            painel = ler_painel_demo(captura, demo[0])
                        except (ValueError, OSError, subprocess.SubprocessError) as erro:
                            erro_painel = erro
                        resultado = tracado.result()
                    else:
                        resultado = diagnosticar(captura)
                    contagem[resultado["julgamento"]["estado"]] += 1
                    hora_quadro = emitir("QUADRO_VISUAL", leitura_s=round(time.monotonic() - inicio, 2),
                                         **resultado)
                    if sequencias is not None:
                        sequencias.observar(resultado["julgamento"], hora_quadro, momento_captura)
                    if demo:
                        leitor, executor, perfil = demo
                        if erro_painel is not None:
                            raise erro_painel
                        if painel is None and not args.executar_demo_visual:
                            painel = ler_painel_demo(captura, leitor)
                        if painel is not None:
                            paineis_legiveis += 1
                        if paralela:
                            emitir("PAINEL_VISUAL", ativo=painel["ativo"], valor=painel["valor"],
                                   expiracao=painel["expiracao"], contador_segundos=painel["contador_segundos"])
                        item = (momento_captura, painel, resultado["julgamento"])
                        if janela and (momento_captura - janela[-1][0] > 8 if args.executar_demo_visual
                                       else not sequencia_coerente(janela[-1], item)):
                            janela.clear()
                        janela.append(item)
                        direcao = candidato_demo(janela, minimo_quadros=minimo_quadros)
                        if direcao:
                            ativo = args.ativo or painel["ativo"]
                            ordem = {"ativo": ativo, "direcao": direcao, "valor": args.valor or painel["valor"]}
                            inicio_sinal = janela[0][0] if args.executar_demo_visual else None
                            if modo_visual:
                                if args.executar_demo_visual:
                                    emitir("SINAL_PARA_CHECAGEM", ativo=ativo, direcao=direcao)
                                (x, y, saldo), referencia, (julgamento, preco) = checagem_visual(
                                    adb, leitor, executor, ordem, item, saldo_demo, saldo_variavel=lote_pratica,
                                    inicio_sinal=inicio_sinal
                                )
                                if args.executar_demo_visual:
                                    painel = referencia[1]
                                    paineis_legiveis += 1
                                if args.medir_desfecho:
                                    try:
                                        medir_desfecho(adb, leitor, referencia, direcao, emitir)
                                    except (ValueError, OSError, subprocess.SubprocessError) as erro:
                                        emitir("SINAL_SEM_COTACAO_VALIDADA", motivo=str(erro))
                                        time.sleep(max(0, min(args.intervalo, fim - time.monotonic())))
                                    else:
                                        break
                                    continue
                                dados_previsao = {}
                                vencimento = None
                                if lote_pratica:
                                    vencimento = vencimento_capturado(painel["expiracao"], referencia[2])
                                    if datetime.now().astimezone() >= vencimento:
                                        raise ValueError("O vencimento já passou antes do toque.")
                                    dados_previsao["tentativa"] = tentativas + 1
                                if args.executar_demo_visual:
                                    dados_previsao["previsao_id"] = uuid4().hex
                                    emitir("PREVISAO_DEMO_REGISTRADA", **dados_previsao, ativo=ativo,
                                           direcao=direcao, valor=ordem["valor"],
                                           expiracao=painel["expiracao"], cotacao_observada=preco,
                                           hora_captura=referencia[2].isoformat(timespec="milliseconds"),
                                           referencias_px=julgamento["referencias_px"],
                                           ruido_px=julgamento["ruido_px"],
                                           quadros_coerentes=len(janela))
                                emitir(f"{evento_toque}_TENTATIVA", **dados_previsao, ativo=ativo, direcao=direcao,
                                       valor=args.valor, expiracao=painel["expiracao"],
                                       segundos_uteis=round(saldo, 2))
                                tentativas += 1
                                try:
                                    executar(adb + ["shell", "input", "tap", str(x), str(y)], timeout=4)
                                except (OSError, subprocess.SubprocessError) as erro:
                                    emitir(f"{evento_toque}_INDETERMINADO", **dados_previsao, motivo=str(erro))
                                    break
                                else:
                                    toques_enviados += 1
                                    emitir(f"{evento_toque}_ENVIADO", **dados_previsao,
                                           recibo="PENDENTE_DE_HISTORICO")
                                if not lote_pratica:
                                    break
                                estado = observar_cotacao_final(
                                    adb, leitor, ativo, julgamento["sentido"], preco, vencimento,
                                    emitir, **dados_previsao
                                )
                                desfechos[estado] += 1
                                if tentativas >= args.tentativas:
                                    break
                                janela.clear()
                                continue
                            ordem["conta"] = "DEMO"
                            x, y, antigos, saldo = checagem_demo(adb, leitor, executor, perfil, ordem, item)
                            emitir("DEMO_CONFERIDA", ativo=args.ativo, direcao=direcao,
                                   segundos_uteis=round(saldo, 2))
                            if args.executar_uma_demo:
                                # Depois de tentar enviar, encerra mesmo sem recibo.
                                emitir("TOQUE_DEMO_TENTATIVA", ativo=args.ativo, direcao=direcao)
                                try:
                                    executar(adb + ["shell", "input", "tap", str(x), str(y)], timeout=4)
                                    recibo = executor.confirmar(adb[2], perfil, ordem, antigos)
                                    if recibo:
                                        emitir("ORDEM_DEMO_CONFIRMADA", recibo=recibo["id"],
                                               ativo=args.ativo, direcao=direcao)
                                    else:
                                        emitir("ORDEM_DEMO_SEM_RECIBO", ativo=args.ativo, direcao=direcao)
                                except (ValueError, OSError, subprocess.SubprocessError, ParseError) as erro:
                                    emitir("ORDEM_DEMO_SEM_RECIBO", motivo=str(erro))
                            break
                except PainelIlegivel as erro:
                    janela.clear()
                    campos_indisponiveis.update(erro.campos)
                    emitir("PAINEL_ILEGIVEL", campos=erro.campos)
                except (ValueError, OSError, subprocess.SubprocessError, ParseError) as erro:
                    janela.clear()
                    if sequencias is not None:
                        if isinstance(erro, PontaVerdeAusente):
                            sequencias.perder_ponta(momento_captura)
                        else:
                            sequencias.fechar()
                    contagem["INCONCLUSIVA"] += 1
                    emitir("INCONCLUSIVA", motivo=str(erro))
                time.sleep(max(0, min(args.intervalo, fim - time.monotonic())))
        except KeyboardInterrupt:
            emitir("INTERROMPIDA")
        finally:
            resumo = {"quadros": dict(contagem)}
            if sequencias is not None:
                sequencias.fechar()
                resumo["candidatos_por_sentido"] = dict(sequencias.contagem)
            if demo:
                emitir("RESUMO_PAINEL_VISUAL", paineis_legiveis=paineis_legiveis,
                       campos_indisponiveis=dict(campos_indisponiveis))
            if lote_pratica:
                emitir("RESUMO_RODADA_PRATICA", limite=args.tentativas, tentativas=tentativas,
                       toques_enviados=toques_enviados, desfechos_observados=dict(desfechos),
                       confirmacao_ordens="HISTORICO_DE_TRADING")
            emitir("FIM_LEITURA_VISUAL", **resumo)


def localizar_botoes_visuais(tela, leitor, paisagem=False):
    """Confere cor, geometria e texto dos dois botões numa captura."""
    if paisagem:
        tela = leitor.imagem(tela, "-resize", "1536x691!", "png:-")
    x0, y0, largura, altura = 1240, 260, 230, 386
    rgb = leitor.imagem(tela, "-crop", f"{largura}x{altura}+{x0}+{y0}",
                       "+repage", "-alpha", "off", "-depth", "8", "rgb:-")
    if len(rgb) != largura * altura * 3:
        raise ValueError("Painel de botões fora das dimensões esperadas.")
    linhas = {"ACIMA": [], "ABAIXO": []}
    for y in range(altura):
        verdes, vermelhos = [], []
        for x in range(largura):
            i = (y * largura + x) * 3
            r, g, b = rgb[i:i + 3]
            if g >= 115 and g - max(r, b) >= 42:
                verdes.append(x)
            if r >= 140 and r - max(g, b) >= 65:
                vermelhos.append(x)
        for rotulo, colunas in (("ACIMA", verdes), ("ABAIXO", vermelhos)):
            if len(colunas) >= 75:
                linhas[rotulo].append((y, colunas[0], colunas[-1]))
    botoes = {}
    for rotulo, linhas_cor in linhas.items():
        faixas = []
        for linha in linhas_cor:
            if not faixas or linha[0] - faixas[-1][-1][0] > 2:
                faixas.append([])
            faixas[-1].append(linha)
        candidatos = [f for f in faixas if 38 <= len(f) <= 100]
        if len(candidatos) != 1:
            raise ValueError(f"Botão {rotulo} ausente, encoberto ou ambíguo.")
        faixa = candidatos[0]
        esquerda = x0 + round(median(linha[1] for linha in faixa))
        direita = x0 + round(median(linha[2] for linha in faixa))
        topo = y0 + faixa[0][0]
        inferior = y0 + faixa[-1][0]
        area = (esquerda, topo, direita - esquerda + 1, inferior - topo + 1)
        texto = leitor.rotulo(leitor.texto(tela, area, paisagem=True))
        if rotulo not in texto:
            raise ValueError(f"A cor do botão {rotulo} foi localizada, mas o texto não foi confirmado.")
        botoes[rotulo] = area
    acima, abaixo = botoes["ACIMA"], botoes["ABAIXO"]
    if (abs(acima[0] - abaixo[0]) > 20 or abs(acima[2] - abaixo[2]) > 25
            or abs(acima[3] - abaixo[3]) > 20 or acima[1] + acima[3] > abaixo[1]):
        raise ValueError("Os botões não formam o painel esperado.")
    return botoes


def resumir_hierarquia(arvore, ativo):
    """Mostra possíveis seletores, sem copiar saldos, URLs ou textos do histórico."""
    grupos = {k: [] for k in ("conta_demo", "conta_real", "ativo", "acima", "abaixo",
                             "expiracao", "valor", "historico", "possivel_recibo")}
    rotulos = {
        "conta_demo": r"conta (?:de prática|demo|de demonstração)|(?:practice|demo) account",
        "conta_real": r"conta real|real account",
        "acima": r"acima|higher",
        "abaixo": r"abaixo|lower",
        "expiracao": r"expiração|vencimento|expiration",
        "valor": r"investimento|investir|valor|montante|investment|amount",
        "historico": r"histórico(?: de trading| de operações)?|trading history",
        "possivel_recibo": r"\b(?:recibo|comprovante|order confirmation|operação aberta|ordem executada)\b",
    }
    total = 0
    for no in arvore.iter("node"):
        if no.get("package") != "com.android.chrome":
            continue
        total += 1
        campos = {chave: " ".join((no.get(chave) or "").split())
                  for chave in ("text", "content-desc")}
        for grupo in grupos:
            if grupo == "ativo":
                chaves = [k for k, v in campos.items() if ativo and v.casefold() == ativo.casefold()]
            elif grupo == "possivel_recibo":
                chaves = [k for k, v in campos.items() if re.search(rotulos[grupo], v, re.I)]
            else:
                chaves = [k for k, v in campos.items() if re.fullmatch(rotulos[grupo], v, re.I)]
            if chaves and len(grupos[grupo]) < 8:
                candidato = {k: no.get(k) for k in
                             ("class", "bounds", "enabled", "clickable", "selected", "checked")
                             if no.get(k)}
                candidato["campos"] = chaves
                if grupo != "possivel_recibo":
                    candidato["rotulo"] = campos[chaves[0]]
                grupos[grupo].append(candidato)
    return {"evento": "INSPECAO_DEMO", "nos_chrome": total, "candidatos": grupos}


def inspecionar_demo(args):
    adb = ["adb", "-s", dispositivo_adb(args.serial)]
    if args.abrir_chrome:
        executar(adb + ["shell", "am", "start", "-a", "android.intent.action.MAIN",
                        "-c", "android.intent.category.LAUNCHER", "-p", "com.android.chrome"])
    ativo_esperado = args.ativo
    alvo = f"a aba de {ativo_esperado}" if ativo_esperado else "o gráfico que já está aberto"
    print(f"Volte para {alvo} no Chrome. Vou aguardar até 60 segundos, sem tocar.", flush=True)
    limite = time.monotonic() + 60
    motivo = "Chrome não detectado."
    ultimo_resultado = None
    remoto = f"/data/local/tmp/aion-inspecao-{uuid4().hex}.xml"
    try:
        while time.monotonic() < limite:
            try:
                checar_chrome(adb)
                time.sleep(0.7)
                checar_chrome(adb)
                executar(adb + ["shell", "rm", "-f", remoto], timeout=4)
                executar(adb + ["shell", "uiautomator", "dump", remoto], timeout=15)
                xml = executar(adb + ["exec-out", "cat", remoto], timeout=8)
                checar_chrome(adb)
            except ChromeForaDeFoco as erro:
                motivo = str(erro)
                time.sleep(1)
                continue
            resultado = resumir_hierarquia(fromstring(xml), ativo_esperado)
            if resultado["candidatos"]["ativo"]:
                resultado["ativo_confirmado_por"] = "acessibilidade"
                print(json.dumps(resultado, ensure_ascii=False, indent=2))
                return
            try:
                import aion_leitor_v6 as leitor
                captura = executar(adb + ["exec-out", "screencap", "-p"], timeout=8)
                checar_chrome(adb)
                tela, paisagem = leitor.normalizar(captura)
                nome = leitor.aba_paisagem(tela) if paisagem else leitor.aba(tela)
                resultado["ativo_por_imagem"] = nome
                resultado["estado_ocr"] = "ATIVO_LIDO" if nome else "ATIVO_ILEGIVEL"
                if nome and ativo_esperado is None:
                    resultado["candidatos"] = resumir_hierarquia(fromstring(xml), nome)["candidatos"]
                    try:
                        painel = leitor.leitura(tela, {}, paisagem)
                        resultado["painel_por_imagem"] = {
                            "botoes_visiveis": bool(painel.get("botoes")),
                            "expiracao_legivel": bool(painel.get("expiracao")),
                            "valor_legivel": bool(painel.get("valor")),
                            "contador_segundos": painel.get("contador_segundos"),
                        }
                        try:
                            resultado["botoes_localizados"] = localizar_botoes_visuais(tela, leitor, paisagem)
                        except (ValueError, OSError, subprocess.SubprocessError) as erro:
                            resultado["botoes_localizados"] = None
                            resultado["motivo_botoes"] = str(erro)
                    except (AttributeError, ValueError, OSError, subprocess.SubprocessError):
                        resultado["painel_por_imagem"] = None
            except ImportError:
                resultado["estado_ocr"] = "LEITOR_NAO_DISPONIVEL"
            except (AttributeError, ValueError, OSError, subprocess.SubprocessError) as erro:
                resultado["estado_ocr"] = type(erro).__name__
            ultimo_resultado = resultado
            nome = resultado.get("ativo_por_imagem")
            if nome and ativo_esperado is None:
                resultado["estado"] = "ATIVO_VISIVEL"
                print(json.dumps(resultado, ensure_ascii=False, indent=2))
                return
            if nome and " ".join(nome.split()).casefold() == " ".join(ativo_esperado.split()).casefold():
                resultado["ativo_confirmado_por"] = "imagem"
                print(json.dumps(resultado, ensure_ascii=False, indent=2))
                return
            if nome:
                print(f"Ativo visível: {nome}. Aguardando {ativo_esperado}.", flush=True)
            time.sleep(1)
        if ultimo_resultado is not None:
            print(json.dumps({**ultimo_resultado, "estado": "INCONCLUSIVA",
                              "motivo": (f"Ativo {ativo_esperado} não confirmado em 60 segundos." if ativo_esperado
                                         else "Ativo da aba ilegível em 60 segundos.")},
                             ensure_ascii=False, indent=2))
            return
        raise ValueError(f"Inspeção não iniciada dentro de 60 segundos. {motivo}")
    finally:
        try:
            executar(adb + ["shell", "rm", "-f", remoto], timeout=4)
        except (OSError, subprocess.SubprocessError):
            pass


def identificar_conta_no_menu(captura, leitor):
    tela, paisagem = leitor.normalizar(captura)
    if paisagem:
        tela = leitor.imagem(tela, "-resize", "1536x691!", "png:-")
    saldos = leitor.contas(tela)
    if not saldos or set(saldos) != {"DEMO", "REAL"} or saldos["DEMO"] == saldos["REAL"]:
        return None
    saldo_ativo = leitor.moeda(leitor.texto(tela, (1015, 35, 174, 36)))
    if not saldo_ativo:
        return None
    return next((tipo for tipo, saldo in saldos.items() if saldo == saldo_ativo), None)


def identificar_aviso_de_conta(captura, leitor):
    tela, paisagem = leitor.normalizar(captura)
    if paisagem:
        tela = leitor.imagem(tela, "-resize", "1536x691!", "png:-")
    return ler_aviso_de_conta(tela, leitor)


def ler_aviso_de_conta(tela, leitor):
    cabecalho = leitor.rotulo(leitor.texto(tela, (284, 536, 410, 34), paisagem=True))
    if cabecalho not in {"SEUTIPODESALDOFOIALTERADO", "SEUTINODESALDOFOIALTERADO"}:
        return None
    tipo = leitor.rotulo(leitor.texto(tela, (285, 569, 242, 39), paisagem=True))
    return {"PARAREAL": "REAL", "PARADEMONSTRACAO": "DEMO"}.get(tipo)


def ler_conta(captura, leitor):
    conta = identificar_aviso_de_conta(captura, leitor)
    if conta:
        return {"conta_ativa": conta, "origem": "aviso_de_alteracao_no_quadro"}
    conta = identificar_conta_no_menu(captura, leitor)
    if conta:
        return {"conta_ativa": conta, "origem": "seletor_no_quadro"}
    return {"conta_ativa": "INCONCLUSIVA"}


def inspecionar_conta(args):
    try:
        import aion_leitor_v6 as leitor
    except ImportError as erro:
        raise ValueError("Coloque aion_leitor_v6.py na mesma pasta do script.") from erro
    adb = ["adb", "-s", dispositivo_adb(args.serial)]
    print("Volte ao Chrome e abra o seletor pela seta ao lado do saldo. Aguardo até 60 segundos.", flush=True)
    fim = time.monotonic() + 60
    motivo = "Seletor sem leitura única da conta ativa."
    while time.monotonic() < fim:
        try:
            checar_chrome(adb)
            captura = executar(adb + ["exec-out", "screencap", "-p"], timeout=8)
            checar_chrome(adb)
            resultado = ler_conta(captura, leitor)
            if resultado["conta_ativa"] != "INCONCLUSIVA":
                print(json.dumps({"evento": "INSPECAO_CONTA", **resultado}))
                return
        except (ValueError, OSError, subprocess.SubprocessError) as erro:
            motivo = str(erro)
        time.sleep(1)
    print(json.dumps({"evento": "INSPECAO_CONTA", "conta_ativa": "INCONCLUSIVA",
                      "motivo": motivo}, ensure_ascii=False))


def setas_no_historico(tela, leitor):
    largura, altura, topo = 24, 460, 227
    rgb = leitor.imagem(tela, "-crop", f"{largura}x{altura}+540+{topo}", "+repage",
                       "-alpha", "off", "-depth", "8", "rgb:-")
    if len(rgb) != largura * altura * 3:
        raise ValueError("Coluna de direção fora do painel esperado.")
    faixas = []
    for y in range(altura):
        faixa = rgb[y * largura * 3:(y + 1) * largura * 3]
        pixels = tuple(zip(faixa[::3], faixa[1::3], faixa[2::3]))
        verdes = sum(g >= 95 and g > max(r, b) + 33 for r, g, b in pixels)
        vermelhos = sum(r >= 112 and r > max(g, b) + 38 for r, g, b in pixels)
        if max(verdes, vermelhos) < 3 or verdes == vermelhos:
            continue
        direcao = "ACIMA" if verdes > vermelhos else "ABAIXO"
        if not faixas or faixas[-1][-1][:2] != (y - 1, direcao):
            faixas.append([])
        faixas[-1].append((y, direcao, max(verdes, vermelhos)))
    return [(topo + (faixa[0][0] + faixa[-1][0]) // 2 - 16, faixa[0][1])
            for faixa in faixas if 7 <= len(faixa) <= 13
            and sum(pixels for _, _, pixels in faixa) >= 65]


def linha_historico(tela, leitor, linha):
    y, direcao = linha
    if y < 224 or y + 50 > 691:
        return None
    hora = leitor.texto(tela, (294, y, 55, 30), paisagem=True)
    if not re.fullmatch(r"(?:[01]\d|2[0-3]):[0-5]\d", hora):
        return None
    data = leitor.texto(tela, (294, y + 32, 57, min(25, 691 - y - 32)), paisagem=True)
    ativo = leitor.texto(tela, (394, y + 1, 142, 30), paisagem=True)
    valor = leitor.texto(tela, (567, y, 63, 31), paisagem=True)
    if (not re.fullmatch(r"[0-3]?\d [A-Z]{3}", data) or not ativo
            or not re.fullmatch(r"(?:R\$|\$|€)\s*\d+(?:[.,]\d{1,2})?", valor)
            or direcao is None):
        return None
    return {"data_visivel": data, "hora_visivel": hora, "ativo_visivel": ativo,
            "ativo_completo": not ativo.endswith((".", "…")),
            "direcao": direcao, "valor": valor}


def ler_historico(captura, leitor):
    tela, paisagem = leitor.normalizar(captura)
    if paisagem:
        tela = leitor.imagem(tela, "-resize", "1536x691!", "png:-")
    titulo = leitor.rotulo(leitor.texto(tela, (286, 137, 207, 31), paisagem=True))
    if titulo != "HISTORICODETRADING":
        raise ValueError("Painel Histórico de trading não reconhecido.")
    setas = setas_no_historico(tela, leitor)
    with ThreadPoolExecutor(max_workers=3) as tarefas:
        linhas = list(tarefas.map(lambda linha: linha_historico(tela, leitor, linha), setas))
    registros = [linha for linha in linhas if linha is not None]
    return {"evento": "INSPECAO_HISTORICO", "registros": registros,
            "linhas_inconclusivas": len(linhas) - len(registros)}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    fonte = parser.add_mutually_exclusive_group(required=True)
    fonte.add_argument("captura", nargs="?", type=Path)
    fonte.add_argument("--ao-vivo", action="store_true")
    fonte.add_argument("--inspecionar-conta", action="store_true", help="identifica a conta ativa pelo seletor ou pelo aviso de alteração")
    fonte.add_argument("--captura-conta", type=Path, help="identifica a conta na imagem salva, sem ADB")
    fonte.add_argument("--captura-botoes", type=Path, help="localiza botões numa captura, sem ADB")
    fonte.add_argument("--captura-historico", type=Path, help="lê as linhas visíveis do histórico, sem ADB")
    fonte.add_argument("--inspecionar-demo", action="store_true", help="lista campos visíveis da tela sem tocar")
    parser.add_argument("--segundos", type=int, default=150)
    parser.add_argument("--intervalo", type=float, default=2.0)
    parser.add_argument("--serial")
    parser.add_argument("--abrir-chrome", action="store_true")
    parser.add_argument("--registro", type=Path, default=Path("aion-leitura-visual.jsonl"))
    modo = parser.add_mutually_exclusive_group()
    modo.add_argument("--ensaio-demo", action="store_true", help="só verifica se o toque seria possível")
    modo.add_argument("--executar-uma-demo", action="store_true", help="permite uma única tentativa na conta demo")
    modo.add_argument("--executar-demo-visual", action="store_true",
                      help="permite tentativa por imagem na conta de prática")
    modo.add_argument("--executar-visual", action="store_true",
                      help="tenta uma operação na conta aberta, usando o ativo visível por padrão")
    modo.add_argument("--medir-desfecho", action="store_true",
                      help="observa a cotação de um sinal no vencimento, sem tocar")
    parser.add_argument("--ativo", help="nome exato do ativo")
    parser.add_argument("--valor", help="valor exato exibido no painel")
    parser.add_argument("--tentativas", type=int, default=1,
                        help="limite de tentativas em uma rodada da conta de prática")
    args = parser.parse_args()
    if (args.ensaio_demo or args.executar_uma_demo or args.executar_demo_visual) and not (args.ao_vivo and args.ativo and args.valor):
        parser.error("O modo demo exige --ao-vivo, --ativo e --valor.")
    if args.executar_visual and not (args.ao_vivo and args.valor):
        parser.error("--executar-visual exige --ao-vivo e --valor.")
    if args.medir_desfecho and not (args.ao_vivo and args.ativo):
        parser.error("--medir-desfecho exige --ao-vivo e --ativo.")
    if not 1 <= args.tentativas <= 10 or (args.tentativas > 1 and not args.executar_demo_visual):
        parser.error("Use de 1 a 10 tentativas. Rodadas acima de uma exigem --executar-demo-visual.")
    if not 1 <= args.segundos <= 3600 or not 0.5 <= args.intervalo <= 60:
        parser.error("Use de 1 a 3600 segundos e intervalo de 0,5 a 60 segundos.")
    try:
        if args.captura_historico:
            import aion_leitor_v6 as leitor
            print(json.dumps(ler_historico(args.captura_historico.read_bytes(), leitor),
                             ensure_ascii=False, indent=2))
        elif args.captura_botoes:
            import aion_leitor_v6 as leitor
            tela, paisagem = leitor.normalizar(args.captura_botoes.read_bytes())
            print(json.dumps({"evento": "INSPECAO_BOTOES",
                              "botoes_localizados": localizar_botoes_visuais(tela, leitor, paisagem)}))
        elif args.captura_conta:
            import aion_leitor_v6 as leitor
            print(json.dumps({"evento": "INSPECAO_CONTA",
                              **ler_conta(args.captura_conta.read_bytes(), leitor)}))
        elif args.inspecionar_conta:
            inspecionar_conta(args)
        elif args.inspecionar_demo:
            inspecionar_demo(args)
        elif args.ao_vivo:
            acompanhar(args)
        else:
            print(json.dumps(diagnosticar(args.captura.read_bytes(), incluir_pontos=True), ensure_ascii=False))
    except (ImportError, ValueError, OSError, subprocess.SubprocessError, ParseError) as erro:
        print(json.dumps({"estado": "INCONCLUSIVA", "motivo": str(erro)}, ensure_ascii=False))
        return 1
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
