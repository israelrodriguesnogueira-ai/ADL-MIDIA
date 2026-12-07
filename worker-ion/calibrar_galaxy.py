#!/usr/bin/env python3
"""Calibração visual local do AION no Galaxy."""
import argparse
import csv
import io
import json
from pathlib import Path
import subprocess
import time

from PIL import Image, ImageDraw


MONITOR = ("asset", "timer", "account_mode")
REGIONS = (*MONITOR, "price", "stake", "open_positions")
POINTS = {"CALL", "PUT", "ACCOUNT_MENU", "SELECT_REAL", "SELECT_DEMO"}


def adb_capture(serial):
    command = ["adb"]
    if serial:
        command.extend(["-s", serial])
    result = subprocess.run(
        [*command, "exec-out", "screencap", "-p"],
        capture_output=True, check=True, timeout=15,
    )
    with Image.open(io.BytesIO(result.stdout)) as image:
        return image.convert("RGB")


def bounds(value, count, width, height, name):
    if (not isinstance(value, list) or len(value) != count
            or any(type(item) is not int for item in value)):
        raise ValueError(f"{name}: informe {count} coordenadas inteiras.")
    if count == 2:
        x, y = value
        valid = 0 <= x < width and 0 <= y < height
    else:
        x, y, right, bottom = value
        valid = 0 <= x < right <= width and 0 <= y < bottom <= height
    if not valid:
        raise ValueError(f"{name}: coordenadas fora dos limites ou invertidas.")
    return value


def config(path, width, height):
    if path is None:
        return {}, {}
    obj = json.loads(path.read_text(encoding="utf-8"))
    if not isinstance(obj, dict):
        raise ValueError("A configuração deve ser um objeto JSON.")
    regions = obj.get("rois", obj if "coords" not in obj else {})
    points = obj.get("coords", {})
    if not isinstance(regions, dict) or not isinstance(points, dict):
        raise ValueError("rois e coords devem ser objetos JSON.")
    if set(regions) - set(REGIONS) or set(points) - POINTS:
        raise ValueError("Há nomes de recortes ou pontos desconhecidos.")
    return (
        {key: bounds(value, 4, width, height, key) for key, value in regions.items()},
        {key: bounds(value, 2, width, height, key) for key, value in points.items()},
    )


def grid(image, step, regions, points):
    overlay = image.copy()
    draw = ImageDraw.Draw(overlay)
    width, height = image.size
    for x in range(0, width, step):
        draw.line((x, 0, x, height - 1), fill="#f5dc55")
        draw.text((x + 3, 3), str(x), fill="white", stroke_width=1, stroke_fill="black")
    for y in range(step, height, step):
        draw.line((0, y, width - 1, y), fill="#69dceb")
        draw.text((4, y + 3), str(y), fill="white", stroke_width=1, stroke_fill="black")
    for name, (left, top, right, bottom) in regions.items():
        draw.rectangle((left, top, right - 1, bottom - 1), outline="#37f47d", width=3)
        draw.text((left, max(0, top - 14)), name, fill="white", stroke_width=1, stroke_fill="black")
    for name, (x, y) in points.items():
        draw.ellipse((x - 8, y - 8, x + 8, y + 8), outline="#ff6161", width=3)
        draw.text((max(0, min(x + 10, width - 90)), y), name, fill="white",
                  stroke_width=1, stroke_fill="black")
    return overlay


def recognize(image, region, name):
    data = io.BytesIO()
    image.crop(region).convert("L").save(data, format="PNG")
    args = ["tesseract", "stdin", "stdout", "--psm", "6" if name == "open_positions" else "7"]
    if name in {"timer", "price", "stake"}:
        allowed = "0123456789" if name == "timer" else "0123456789.,"
        args.extend(["-c", "tessedit_char_whitelist=" + allowed])
    output = subprocess.run(
        [*args, "tsv"], input=data.getvalue(), capture_output=True, check=True, timeout=15,
    ).stdout.decode("utf-8")
    words = [
        (row["text"].strip(), float(row["conf"]))
        for row in csv.DictReader(io.StringIO(output), delimiter="\t")
        if row["text"].strip()
    ]
    if not words:
        return "", None
    return " ".join(word for word, _ in words), round(min(score for _, score in words), 1)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--imagem", type=Path, help="Usa uma captura existente em vez do ADB.")
    parser.add_argument("--config", type=Path, help="JSON opcional com rois e coords.")
    parser.add_argument("--saida", type=Path, default=Path("grade_calibracao.png"))
    parser.add_argument("--exportar", type=Path, help="Exporta apenas os três recortes do monitor.")
    parser.add_argument("--ocr", action="store_true", help="Executa Tesseract nos recortes configurados.")
    parser.add_argument("--serial", help="Seleciona o Galaxy quando houver mais de um dispositivo ADB.")
    parser.add_argument("--atraso", type=int, choices=range(31), default=0,
                        metavar="SEGUNDOS", help="Tempo para voltar ao Chrome antes de capturar (0 a 30).")
    parser.add_argument("--passo", type=int, choices=(25, 50, 100, 200), default=100)
    args = parser.parse_args()
    try:
        if args.imagem:
            with Image.open(args.imagem) as source:
                image = source.convert("RGB")
        else:
            if args.atraso:
                print(f"Volte à tela a calibrar. Captura em {args.atraso} s.", flush=True)
                time.sleep(args.atraso)
            image = adb_capture(args.serial)
        regions, points = config(args.config, *image.size)
        if args.exportar and any(name not in regions for name in MONITOR):
            raise ValueError("Para exportar, informe asset, timer e account_mode em rois.")
        if args.ocr and not regions:
            raise ValueError("Informe ao menos um recorte para usar --ocr.")
        grid(image, args.passo, regions, points).save(args.saida)
        print(f"{image.width} × {image.height} px. Grade: {args.saida.resolve()}")
        if args.ocr:
            for name, box in regions.items():
                value, confidence = recognize(image, box, name)
                print(f"{name}: {json.dumps(value, ensure_ascii=False)} (confiança: {confidence})")
        if args.exportar:
            profile = {name: regions[name] for name in MONITOR}
            args.exportar.write_text(json.dumps(profile, indent=2) + "\n", encoding="utf-8")
            print(f"Perfil do monitor: {args.exportar.resolve()}")
    except subprocess.CalledProcessError as error:
        message = error.stderr.decode("utf-8", errors="replace").strip()
        parser.exit(1, f"Calibração interrompida: {message or error}\n")
    except (OSError, ValueError, subprocess.TimeoutExpired) as error:
        parser.exit(1, f"Calibração interrompida: {error}\n")


if __name__ == "__main__":
    main()
