"""Initial persistent task engine; no external actions are enabled."""
import sqlite3
import json
import uuid

class Engine:
    def __init__(self, path="aion.db"):
        self.db = sqlite3.connect(path)
        self.db.execute("CREATE TABLE IF NOT EXISTS tasks (id TEXT PRIMARY KEY, goal TEXT NOT NULL, state TEXT NOT NULL, result TEXT)")
        self.db.commit()

    def submit(self, goal):
        if not goal.strip():
            raise ValueError("Empty goal")
        key = str(uuid.uuid4())
        self.db.execute("INSERT INTO tasks VALUES (?, ?, 'pending', NULL)", (key, goal))
        self.db.commit()
        return key

    def run_next(self, handler):
        row = self.db.execute("SELECT id, goal FROM tasks WHERE state='pending' ORDER BY rowid LIMIT 1").fetchone()
        if not row:
            return None
        key, goal = row
        try:
            result = json.dumps(handler(goal), ensure_ascii=False)
            state = "completed"
        except Exception as exc:
            result = json.dumps({"error": str(exc)})
            state = "failed"
        self.db.execute("UPDATE tasks SET state=?, result=? WHERE id=?", (state, result, key))
        self.db.commit()
        return key, state
