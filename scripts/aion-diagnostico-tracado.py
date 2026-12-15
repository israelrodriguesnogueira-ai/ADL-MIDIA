"""Diagnóstico do traçado da IQ Option em capturas salvas. Sem acesso ao ADB."""
import argparse
import json
import shutil
import subprocess
from pathlib import Path
from statistics import median

LARGURA, ALTURA = 1000, 450


def renderizar(arquivo):
    magick = shutil.which("magick")
    if not magick:
        raise ValueError("O comando magick é necessário.")
    def executar(*args):
        return subprocess.run([magick, str(arquivo), *args], capture_output=True,
                              check=True, timeout=15).stdout
    largura, altura = map(int, executar("-format", "%w %h", "info:").split())
    orientacao = ("-rotate", "-90") if altura > largura else ()
    if not orientacao:
        raise ValueError("O diagnóstico foi calibrado para a captura do Galaxy em retrato.")
    rgb = executar(*orientacao, "-resize", f"{LARGURA}x{ALTURA}!", "-alpha", "off",
                   "-colorspace", "sRGB", "-depth", "8", "rgb:-")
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
        raise ValueError("Ponta verde do traçado não identificada.")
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


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("captura", type=Path)
    args = parser.parse_args()
    try:
        rgb = renderizar(args.captura)
        ponta = ponta_verde(rgb)
        pontos, cobertura = seguir_linha(rgb, ponta)
    except (ValueError, OSError, subprocess.SubprocessError) as erro:
        print(json.dumps({"estado": "INCONCLUSIVA", "motivo": str(erro)}, ensure_ascii=False))
        return
    alturas = [y for _, y in pontos]
    print(json.dumps({
        "estado": "TRACADO_EXTRAIDO", "ponta_px": ponta,
        "amplitude_vertical_px": max(alturas) - min(alturas),
        "variacao_mediana_por_coluna_px": median(abs(a - b) for a, b in zip(alturas, alturas[1:])),
        "cobertura_contraste": round(cobertura, 3),
        "julgamento": julgar_tracado(pontos),
        "pontos_px": pontos,
    }, ensure_ascii=False))


if __name__ == "__main__":
    main()
