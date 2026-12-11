"""Read-only physical DEMO validation; never submits orders."""
import json
from pathlib import Path
from physical_probe import probe
from worker_ocr_adapter import inspect_capture

def validate():
    evidence=probe()
    reading=inspect_capture(Path(evidence["capture"]))
    return {"evidence":evidence,"reading":reading,
            "demo_confirmed":reading.get("is_demo") is True,
            "physical_execution":False,
            "blocker":"POSITION_AND_SETTLEMENT_NOT_VERIFIED"}

if __name__=="__main__":
    print(json.dumps(validate(),ensure_ascii=False))
