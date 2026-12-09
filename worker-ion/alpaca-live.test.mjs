import assert from "node:assert/strict";
import test from "node:test";
import { createAlpacaLiveClass } from "./alpaca-live.mjs";

function fixture() {
  const data = new Map();
  const clicks = [];
  let launches = 0;
  let closed = 0;
  let url = "https://app.alpaca.markets/account/login";
  const target = { _targetId: "target", page: async () => page };
  const page = {
    setViewport: async () => {}, setRequestInterception: async () => {},
    on() {}, goto: async value => { url = value; }, url: () => url,
    target: () => target, screenshot: async () => new Uint8Array([1, 2]),
    evaluate: async () => ({ title: "Alpaca", text: "Paper Trading" }),
    mouse: { click: async (...position) => { clicks.push(position); } },
  };
  const browser = {
    sessionId: () => "browser", newPage: async () => page, targets: () => [target],
    disconnect() {}, close: async () => { closed++; },
  };
  const ObjectClass = createAlpacaLiveClass({
    launch: async () => { launches++; return browser; },
    connect: async () => browser,
  });
  const storage = {
    get: async key => data.get(key), put: async (key, value) => data.set(key, value),
    delete: async key => data.delete(key), setAlarm: async () => {},
  };
  const instance = new ObjectClass({ storage }, {});
  const call = (action, id, body) => instance.fetch(new Request("https://aion.test/api/alpaca-live/" + action, {
    method: body === undefined ? "GET" : "POST",
    headers: id ? { "X-Aion-Session": id } : {},
    body: body === undefined ? undefined : JSON.stringify(body),
  }));
  return { call, clicks, launches: () => launches, closed: () => closed, setUrl: value => { url = value; } };
}

test("reuses a browser, sends frames without browser credentials and closes explicitly", async () => {
  const f = fixture();
  const first = await f.call("open", null, {});
  assert.equal(first.status, 201);
  const session = await first.json();
  assert.deepEqual(Object.keys(session).sort(), ["expires", "id", "mode", "revision"]);
  assert.equal((await (await f.call("open", null, {})).json()).id, session.id);
  assert.equal(f.launches(), 1);
  assert.equal((await f.call("frame", "wrong")).status, 409);
  const frame = await f.call("frame", session.id);
  assert.equal(frame.headers.get("Content-Type"), "image/jpeg");
  assert.equal(frame.headers.get("X-Aion-Revision"), "0");
  await f.call("close", session.id, {});
  assert.equal(f.closed(), 1);
  assert.equal((await f.call("frame", session.id)).status, 410);
});

test("serializes competing takeovers, pauses Aion and rejects stale manual input", async () => {
  const f = fixture();
  const { id } = await (await f.call("open", null, {})).json();
  const take = () => f.call("control", id, { mode: "user", revision: 0 });
  const [winner, loser] = await Promise.all([take(), take()]);
  const manual = await winner.json();
  assert.equal(loser.status, 409);
  assert.equal((await f.call("read", id, { revision: 1 })).status, 409);
  const click = { type: "click", x: 12, y: 30, revision: 1 };
  assert.equal((await f.call("input", id, click)).status, 409);
  assert.equal((await f.call("input", id, { ...click, userLease: manual.userLease })).status, 200);
  assert.deepEqual(f.clicks, [[12, 30]]);
  f.setUrl("https://app.alpaca.markets/paper/dashboard");
  const release = await f.call("control", id, { mode: "aion", revision: 1, userLease: manual.userLease });
  assert.deepEqual((await release.json()).reading, {
    paper: true, path: "/paper/dashboard", title: "Alpaca", text: "Paper Trading",
  });
  assert.equal((await f.call("input", id, { ...click, userLease: manual.userLease })).status, 409);
});

test("withholds non-Paper content even when the remote page contains a Paper label", async () => {
  const f = fixture();
  const { id } = await (await f.call("open", null, {})).json();
  f.setUrl("https://app.alpaca.markets/live/dashboard");
  const result = await f.call("read", id, { revision: 0 });
  assert.deepEqual(await result.json(), { paper: false, path: "/live/dashboard", title: null, text: null });
});

test("releases unused browser time after a confirmed early close", async () => {
  const f = fixture();
  for (let i = 0; i < 3; i++) {
    const opened = await f.call("open", null, {});
    assert.equal(opened.status, 201);
    const { id } = await opened.json();
    assert.equal((await f.call("close", id, {})).status, 200);
  }
  assert.equal(f.closed(), 3);
});
