import argparse
import os
import threading
import sys
import tempfile
import unicodedata
from xml.etree import ElementTree
from pathlib import Path
import csv
import getpass
import io
import json
import re
import shutil
import socket
import subprocess
import time
from urllib.parse import urlsplit


TARGET = "https://iqoption.com/"
FIELDS = ("asset", "timer", "account_mode")
BOX = re.compile(r"\d+,\d+,\d+,\d+")


def run(args, data=None, timeout=12):
    return subprocess.run(
        args, input=data, capture_output=True, check=True, timeout=timeout,
    ).stdout


def read_regions(path):
    with open(path, encoding="utf-8") as file:
        regions = json.load(file)
    if not isinstance(regions, dict):
        raise ValueError("Calibração inválida.")
    reference = regions.pop("reference_size", None)
    if "rois" in regions:
        regions = regions["rois"]
    if not isinstance(regions, dict):
        raise ValueError("Recortes inválidos.")
    if reference is not None and (not isinstance(reference, list) or len(reference) != 2
                                  or any(type(v) is not int or v <= 0 for v in reference)):
        raise ValueError("Resolução de referência inválida.")
    if not set(FIELDS) <= set(regions) <= (set(FIELDS) | {'stake'}):
        raise ValueError("Informe os recortes asset, timer e account_mode.")
    for name, box in regions.items():
        if not isinstance(box, list) or not BOX.fullmatch(",".join(map(str, box))):
            raise ValueError(f"Recorte inválido: {name}.")
        x1, y1, x2, y2 = box
        if x1 >= x2 or y1 >= y2:
            raise ValueError(f"Recorte invertido: {name}.")
    return regions, reference


def mdns_adb_candidates(discovery, local_ip):
    candidates = []
    for service in discovery.splitlines():
        fields = service.split()
        if len(fields) != 3 or fields[1].rstrip(".") != "_adb-tls-connect._tcp":
            continue
        address, _, port = fields[2].rpartition(":")
        if not (address and port.isascii() and port.isdecimal() and 0 < int(port) <= 65535):
            continue
        candidates.append(f"127.0.0.1:{port}")
        if address == local_ip:
            candidates.append(fields[2])
    return candidates


def adb_serial():
    lines = run(["adb", "devices"]).decode().splitlines()
    devices = [parts[0] for line in lines if len(parts := line.split()) == 2 and parts[1] == "device"]
    if not devices:
        candidates = []
        try:
            port = run(["getprop", "service.adb.tls.port"], timeout=3).decode().strip()
            if port.isascii() and port.isdecimal() and 0 < int(port) <= 65535:
                candidates.append(f"127.0.0.1:{port}")
        except (OSError, subprocess.SubprocessError):
            pass
        local_ip = None
        try:
            with socket.socket(socket.AF_INET, socket.SOCK_DGRAM) as link:
                link.connect(("192.0.2.1", 9))
                local_ip = link.getsockname()[0]
        except OSError:
            pass
        try:
            discovery = run(["adb", "mdns", "services"], timeout=4).decode()
            candidates.extend(mdns_adb_candidates(discovery, local_ip))
        except (OSError, subprocess.SubprocessError):
            pass
        candidates.append("127.0.0.1:39139")
        if local_ip == "192.168.15.3":
            candidates.append(f"{local_ip}:39139")
        for serial in dict.fromkeys(candidates):
            try:
                run(["adb", "connect", serial], timeout=5)
                if run(["adb", "-s", serial, "get-state"], timeout=5).strip() == b"device":
                    return serial
            except (OSError, subprocess.SubprocessError):
                continue
    if len(devices) != 1:
        raise ValueError("Conecte exatamente um aparelho autorizado ao ADB.")
    return devices[0]


def valid_asset(name):
    return (
        2 <= len(name) <= 64
        and any(unicodedata.category(char).startswith("L") for char in name)
        and not any(mark in name for mark in ("…", "..."))
        and name.casefold() not in {"blitz", "digital", "forex", "opções", "cfd", "otc", "demo", "conta demo"}
        and all(unicodedata.category(char)[0] in "LMN" or char in " .+&'()/_-" for char in name)
    )


def recognize(image, size, box, digits=False, asset_row=False):
    x1, y1, x2, y2 = box
    if x2 > size[0] or y2 > size[1]:
        raise ValueError("O recorte não cabe na tela atual.")
    geometry = f"{x2 - x1}x{y2 - y1}+{x1}+{y1}"
    crop = run(["magick", "-", "-crop", geometry, "+repage", "-colorspace",
                "Gray", "-auto-level", "-filter", "Catrom", "-resize", "300%", "png:-"], image)
    args = ["tesseract", "stdin", "stdout", "--psm", "11" if digits or asset_row else "7"]
    args.append("tsv")
    rows = csv.DictReader(io.StringIO(run(args, crop).decode()), delimiter="\t")
    recognized = [row for row in rows if row["text"].strip()]
    if asset_row:
        lines = {}
        for row in recognized:
            line_id = tuple(row[key] for key in ("block_num", "par_num", "line_num"))
            lines.setdefault(line_id, []).append((row["text"].strip(), float(row["conf"])))
        matches = []
        for line in lines.values():
            name = " ".join(word for word, _ in line)
            score = min(score for _, score in line)
            if score >= 85 and valid_asset(name):
                matches.append((name, score / 100))
        if len(matches) != 1:
            raise ValueError("Ativo ausente ou ambíguo na faixa de abas.")
        return matches[0]
    words = [(row["text"].strip(), float(row["conf"])) for row in recognized]
    if digits:
        candidates = [row for row in recognized
                      if re.fullmatch(r"[0-9]{2}:[0-5][0-9]", row["text"].strip())
                      and float(row["conf"]) >= 85]
        if len(candidates) != 1:
            raise ValueError("Contador ausente ou ambíguo na faixa do gráfico.")
        row = candidates[0]
        center_y = y1 + (int(row["top"]) + int(row["height"]) / 2) / 3
        return row["text"].strip(), float(row["conf"]) / 100, center_y
    if not words or min(score for _, score in words) < 85:
        raise ValueError("Leitura OCR abaixo da confiança mínima.")
    return " ".join(word for word, _ in words), min(score for _, score in words) / 100


class ScreenError(ValueError):
    pass


def chrome_in_foreground(report):
    return any(
        "com.android.chrome/" in line
        for line in report.splitlines()
        if re.match(r"\s*(?:mResumedActivity|topResumedActivity|mCurrentFocus|mFocusedApp)\s*[:=]", line)
    )


def selected_asset(adb, box, size):
    result = run(adb + ["exec-out", "uiautomator", "dump", "/dev/tty"], timeout=8)
    start = result.find(b"<hierarchy")
    end = result.find(b"</hierarchy>", start)
    if start == -1 or end == -1:
        raise ValueError("O Android não retornou a hierarquia da tela.")
    root = ElementTree.fromstring(result[start:end + len(b"</hierarchy>")])
    _, top, _, bottom = box
    padding = round(size[1] * 0.025)
    labels = set()
    for node in root.iter("node"):
        if node.get("selected") != "true" or node.get("package") != "com.android.chrome":
            continue
        bounds = re.fullmatch(r"\[(\d+),(\d+)\]\[(\d+),(\d+)\]", node.get("bounds", ""))
        if not bounds:
            continue
        left, y1, right, y2 = map(int, bounds.groups())
        if not (0 <= left < right <= size[0] and top - padding <= y1 < y2 <= bottom + padding):
            continue
        for child in node.iter("node"):
            for key in ("text", "content-desc"):
                label = " ".join(child.get(key, "").split())
                if valid_asset(label):
                    labels.add(label)
    if len(labels) != 1:
        raise ValueError("O Android não identificou uma única aba de ativo selecionada.")
    return labels.pop(), 1.0


def read_market(adb, regions, reference):
    activity = run(adb + ["shell", "dumpsys", "activity", "activities"]).decode()
    if not chrome_in_foreground(activity):
        windows = run(adb + ["shell", "dumpsys", "window", "windows"]).decode()
        if not chrome_in_foreground(windows):
            raise ScreenError("ERROR_CHROME_BACKGROUND")
    raw = run(adb + ["exec-out", "screencap", "-p"])
    return read_market_image(raw, regions, reference, adb)


def read_price_label(image, size, center_y):
    width, height = size
    radius = max(8, round(height * 0.009))
    box = [round(width * 0.846), max(0, round(center_y) - radius),
           round(width * 0.98), min(height, round(center_y) + radius)]
    value, _ = recognize(image, size, box)
    value = re.sub(r"\s+", "", value)
    if not re.fullmatch(r"(?:[0-9]{1,12}|[0-9]{1,3}(?:,[0-9]{3})+)\.[0-9]{2,10}", value):
        raise ValueError("Cotação não reconhecida.")
    price = value.replace(",", "")
    if float(price) <= 0:
        raise ValueError("Cotação inválida.")
    return price


def read_market_image(image, regions, reference=None, adb=None):
    width, height = map(int, run(["magick", "identify", "-format", "%w %h", "-"], image).split())
    size = (width, height)
    if reference:
        sx, sy = width / reference[0], height / reference[1]
        if abs(sx / sy - 1) > 0.01:
            raise ScreenError("ERROR_SCREEN_RATIO")
        regions = {
            name: [round(x1 * sx), round(y1 * sy), round(x2 * sx), round(y2 * sy)]
            for name, (x1, y1, x2, y2) in regions.items()
        }
    try:
        x1, y1, _, y2 = regions["asset"]
        asset, a = recognize(image, size, [x1, y1, round(width * 0.95), y2], asset_row=True)
    except ValueError as error:
        if adb is None:
            raise ScreenError("ERROR_OCR_ASSET") from error
        try:
            asset, a = selected_asset(adb, regions["asset"], size)
        except (ValueError, OSError, subprocess.SubprocessError, ElementTree.ParseError) as fallback_error:
            raise ScreenError("ERROR_OCR_ASSET") from fallback_error
    try:
        timer, t, timer_y = recognize(image, size, regions["timer"], digits=True)
    except ValueError as error:
        raise ScreenError("ERROR_OCR_TIMER") from error
    try:
        mode, m = recognize(image, size, regions["account_mode"])
    except ValueError as error:
        raise ScreenError("ERROR_OCR_MODE") from error
    symbol = asset.upper().replace(" ", "")
    if re.fullmatch(r"[A-Z]{3}/[A-Z]{3}(?:\(OTC\))?", symbol):
        asset = symbol
    minutes, seconds = map(int, timer.split(":"))
    timer_sec = minutes * 60 + seconds
    if timer_sec > 999:
        raise ScreenError("ERROR_OCR_TIMER")
    if mode.upper() not in {"DEMO", "DEMONSTRAÇÃO", "CONTA DEMO", "CONTA DE PRÁTICA"}:
        return {"state": "ERROR_NOT_DEMO", "market": None}
    stake = None
    if "stake" in regions:
        try:
            amount, _ = recognize(image, size, regions["stake"])
            if re.fullmatch(r"[0-9]{1,8}(?:[.,][0-9]{1,2})?", amount):
                stake = amount.replace(",", ".")
        except (ValueError, OSError, subprocess.SubprocessError):
            pass
    price = None
    try:
        price = read_price_label(image, size, timer_y)
    except (ValueError, OSError, subprocess.SubprocessError):
        pass
    return {
        "state": "MONITORING",
        "market": {
            "asset": asset,
            "timer_sec": timer_sec,
            "account_mode": "DEMO",
            "confidence": min(a, t, m),
            "stake": stake,
            "price": price,
        },
    }


def request(origin, task, token, payload):
    headers = f"Authorization: Bearer {token}\nContent-Type: application/json\n"
    endpoint = f"{origin}/api/galaxy/monitor/{task}/sync"
    data = json.dumps(payload, separators=(",", ":"))
    result = subprocess.run(
        ["curl", "-sS", "--max-time", "10", "-w", "\\n%{http_code}", "-H", "@-",
         "--data-binary", data, endpoint],
        input=headers.encode(), capture_output=True, timeout=12,
    )
    if result.returncode:
        raise ValueError(f"Falha de rede ao falar com o painel (curl {result.returncode}).")
    body, _, status = result.stdout.rpartition(b"\n")
    if not status.startswith(b"2"):
        raise ValueError(f"Painel retornou HTTP {status.decode(errors='replace')} ({payload.get('state')}).")
    return json.loads(body)


def monitor(args, session_token=None):
    missing = [name for name in ('adb', 'curl', 'magick', 'tesseract') if not shutil.which(name)]
    if missing:
        raise ValueError('Ferramentas ausentes: ' + ', '.join(missing))
    regions, reference = read_regions(args.regions)
    host = urlsplit(args.origin)
    if (host.scheme != "https" or not host.hostname or host.username or host.password
            or host.path not in ("", "/") or host.query or host.fragment):
        raise ValueError("Informe a origem HTTPS do AION.")
    if not re.fullmatch(r"[0-9a-f-]{36}", args.task):
        raise ValueError("ID de tarefa inválido.")
    token = session_token or getpass.getpass("Código temporário do monitor: ").strip()
    if not re.fullmatch(r"[0-9a-f]{64}", token):
        raise ValueError("Código temporário inválido.")
    if session_token is None and input("Autoriza abrir a IQ Option e enviar leituras do modo demo ao painel? [s/N] ").lower() != "s":
        return

    origin = f"https://{host.netloc}"
    if session_token is None:
        command = request(origin, args.task, token, {"state": "IDLE"})
        if command.get("action") != "OPEN_BROWSER":
            raise ValueError("O painel não retornou uma autorização de abertura.")
    try:
        adb = ["adb", "-s", adb_serial()]
    except (ValueError, OSError, subprocess.SubprocessError):
        request(origin, args.task, token, {"state": "ERROR_ADB", "seq": 1})
        raise
    try:
        run(adb + ["shell", "am", "start", "-W", "-a",
                   "android.intent.action.VIEW", "-d", TARGET, "-p", "com.android.chrome"])
    except (OSError, subprocess.SubprocessError):
        request(origin, args.task, token, {"state": "ERROR_OPENING", "seq": 1})
        raise
    print("Chrome aberto. Aguardando a sala de demonstração no Galaxy.")
    print("Pressione Ctrl+C no Termux para encerrar o cliente.")
    next_focus_attempt = time.monotonic() + 4
    for seq in range(1, 121):
        time.sleep(1)
        try:
            connected = run(adb + ["get-state"]).strip() == b"device"
        except (OSError, subprocess.SubprocessError):
            connected = False
        if not connected:
            try:
                adb = ["adb", "-s", adb_serial()]
                connected = run(adb + ["get-state"]).strip() == b"device"
            except (ValueError, OSError, subprocess.SubprocessError):
                pass
        if not connected:
            telemetry = {"state": "ERROR_ADB"}
        else:
            try:
                telemetry = read_market(adb, regions, reference)
            except ScreenError as error:
                telemetry = {"state": str(error)}
                now = time.monotonic()
                if str(error) == "ERROR_CHROME_BACKGROUND" and now >= next_focus_attempt:
                    next_focus_attempt = now + 15
                    try:
                        run(adb + ["shell", "am", "start", "-a", "android.intent.action.MAIN",
                                   "-c", "android.intent.category.LAUNCHER", "-p", "com.android.chrome"],
                            timeout=6)
                    except (OSError, subprocess.SubprocessError):
                        telemetry = {"state": "ERROR_OPENING"}
            except (OSError, subprocess.SubprocessError):
                telemetry = {"state": "ERROR_SCREEN_TOOL"}
            except ValueError:
                telemetry = {"state": "ERROR_OCR_UNCERTAIN"}
        telemetry["seq"] = seq
        for attempt in range(3):
            try:
                response = request(origin, args.task, token, telemetry)
                break
            except (OSError, ValueError, subprocess.SubprocessError):
                if attempt == 2:
                    raise
                time.sleep(1)
        if response.get("action") == "STOP":
            break
    request(origin, args.task, token, {"state": "STOPPED", "seq": 121})


def resident(args):
    origin = args.origin.rstrip("/")
    if origin != "https://aion-galaxy-homologacao.israelrodriguesnogueira.workers.dev":
        raise ValueError("Endereço de homologação inválido.")
    read_regions(args.regions)
    missing = [name for name in ("adb", "curl", "magick", "tesseract") if not shutil.which(name)]
    if missing:
        raise ValueError("Ferramentas ausentes: " + ", ".join(missing))
    key = Path.home() / ".aion-galaxy-demo-key"
    if not key.exists():
        token = getpass.getpass("Chave do Galaxy gerada no painel: ").strip()
        if not re.fullmatch(r"[0-9a-f]{64}", token):
            raise ValueError("Chave inválida.")
        with os.fdopen(os.open(key, os.O_WRONLY | os.O_CREAT | os.O_EXCL, 0o600), "w") as file:
            file.write(token)
    token = key.read_text().strip()

    def device_request(operation):
        result = run(
            ["curl", "-fsS", "--max-time", "10", "-H", "@-", "-X", "POST",
             origin + "/api/galaxy/device/" + operation],
            f"Authorization: Bearer {token}\n".encode(),
        )
        return json.loads(result)

    def heartbeat():
        while True:
            try:
                device_request("heartbeat")
            except (OSError, ValueError, subprocess.SubprocessError):
                pass
            time.sleep(5)

    threading.Thread(target=heartbeat, daemon=True).start()
    print("Cliente demo ativo. Aguardando sessão do painel.", flush=True)
    next_update = time.monotonic() + 60
    while True:
        try:
            if time.monotonic() >= next_update:
                next_update = time.monotonic() + 60
                source_path = Path(__file__).resolve()
                source = run(["curl", "-fsS", "--max-time", "10",
                              origin + "/aion-monitor.py"])
                if source != source_path.read_bytes() and b"def resident(args):" in source:
                    compile(source, str(source_path), "exec")
                    with tempfile.NamedTemporaryFile(dir=source_path.parent, delete=False) as file:
                        file.write(source)
                    os.replace(file.name, source_path)
                    os.execv(sys.executable, [sys.executable, str(source_path), *sys.argv[1:]])
            adb_serial()
            task = device_request("poll")["task"]
            if task:
                args.task = task["id"]
                monitor(args, task["token"])
        except (OSError, ValueError, subprocess.SubprocessError) as error:
            print(f"Cliente demo: {error}", flush=True)
        time.sleep(5)


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("origin")
    parser.add_argument("task")
    parser.add_argument("regions")
    parser.add_argument("--resident", action="store_true")
    args = parser.parse_args()
    try:
        if args.resident:
            resident(args)
        else:
            monitor(args)
    except KeyboardInterrupt:
        print("\nMonitor interrompido no Galaxy.")
    except (ValueError, OSError, subprocess.SubprocessError) as error:
        parser.exit(1, f"Monitor interrompido: {error}\n")


if __name__ == "__main__":
    main()
