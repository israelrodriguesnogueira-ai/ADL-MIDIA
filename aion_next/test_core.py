import unittest
import tempfile
from pathlib import Path
from core import Engine

class EngineTests(unittest.TestCase):
    def test_persistence(self):
        with tempfile.TemporaryDirectory() as folder:
            path = str(Path(folder) / "tasks.db")
            engine = Engine(path)
            key = engine.submit("test")
            engine.db.close()
            engine = Engine(path)
            self.assertEqual(engine.run_next(lambda goal: {"goal": goal}), (key, "completed"))
            self.assertIsNone(engine.run_next(str))
            engine.db.close()

    def test_failure(self):
        engine = Engine(":memory:")
        key = engine.submit("test")
        def fail(goal):
            raise RuntimeError("test failure")
        self.assertEqual(engine.run_next(fail), (key, "failed"))
        engine.db.close()

if __name__ == "__main__":
    unittest.main()
