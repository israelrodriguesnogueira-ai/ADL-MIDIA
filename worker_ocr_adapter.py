"""Load existing OCR without modifying its safety gate."""
import importlib.util
from pathlib import Path
from PIL import Image

def inspect_capture(path):
    module_path=Path(__file__).resolve().parent/"worker-ion"/"aion_ocr.py"
    spec=importlib.util.spec_from_file_location("aion_ocr",module_path)
    if spec is None or spec.loader is None:
        raise RuntimeError("OCR_MODULE_MISSING")
    module=importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    with Image.open(path) as image:
        return module.read(image)
