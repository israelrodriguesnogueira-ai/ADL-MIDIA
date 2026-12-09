const ALPACA_HOST = "app.alpaca.markets";
const ALPACA_LOGIN = "https://app.alpaca.markets/account/login";
const SESSION_MS = 180_000;
const SESSION_RESERVE_MS = SESSION_MS + 80_000;
const DAILY_BUDGET_MS = 540_000;
const VIEWPORT = { width: 960, height: 640 };
const PREFIX = "/api/alpaca-live/";
const ACTIONS = new Map([
  ["session", "GET"], ["open", "POST"], ["frame", "GET"],
  ["control", "POST"], ["input", "POST"], ["read", "POST"], ["close", "POST"],
]);
const ALLOWED_KEYS = new Set([
  "Enter", "Tab", "Escape", "Backspace", "Delete", "ArrowLeft", "ArrowRight",
  "ArrowUp", "ArrowDown", "Home", "End", "PageUp", "PageDown",
]);

function reply(data, status = 200) {
  return Response.json(data, { status, headers: { "Cache-Control": "no-store" } });
}

function today() {
  return new Date().toISOString().slice(0, 10);
}

function alpacaUrl(value) {
  const url = URL.parse(value);
  return url?.origin === "https://" + ALPACA_HOST ? url : null;
}

function isPaperPage(url, text) {
  if (!url || !/^\/paper(?:\/|$)/i.test(url.pathname)) return false;
  return /\bpaper (?:trading|account)\b/i.test(text);
}

async function snapshot(page) {
  const url = alpacaUrl(page.url());
  if (!url) return { paper: false, path: null, title: null, text: null };
  if (!/^\/paper(?:\/|$)/i.test(url.pathname)) {
    return { paper: false, path: url.pathname, title: null, text: null };
  }
  const pageState = await page.evaluate(() => ({
    title: document.title.slice(0, 120),
    text: (document.body?.innerText ?? "").slice(0, 3000),
  }));
  // The page may navigate during evaluation. Release data only from the same Paper page.
  if (page.url() !== url.href || !isPaperPage(url, pageState.text)) {
    return { paper: false, path: url.pathname, title: null, text: null };
  }
  return { paper: true, path: url.pathname, ...pageState };
}

function publicSession(session) {
  const { id, mode, revision, expires } = session;
  return { id, mode, revision, expires };
}

async function closeBrowser(driver, binding, browserId) {
  try {
    const browser = await driver.connect(binding, browserId);
    await browser.close();
    return true;
  } catch {
    // Retain the reservation when the provider cannot acknowledge closure.
    return false;
  }
}

export function createAlpacaLiveClass(driver) {
  return class AlpacaLiveSession {
    constructor(state, env) {
      this.storage = state.storage;
      this.binding = env.ION_ALPACA_BROWSER;
      this.queue = Promise.resolve();
    }

    run(action) {
      const result = this.queue.then(action);
      this.queue = result.catch(() => {});
      return result;
    }

    fetch(request) {
      return this.run(async () => {
        const action = new URL(request.url).pathname.slice(PREFIX.length);
        if (ACTIONS.get(action) !== request.method) return reply({ error: "Ação indisponível." }, 405);
        try {
          return await this.handle(action, request);
        } catch {
          return reply({ error: "Não foi possível concluir a ação no navegador remoto." }, 502);
        }
      });
    }

    alarm() {
      return this.run(async () => {
        const session = await this.storage.get("session");
        if (session && session.expires <= Date.now()) await this.end(session);
      });
    }

    async end(session) {
      await this.storage.delete("session");
      const closed = await closeBrowser(driver, this.binding, session.browserId);
      if (closed && session.budgetDay) await this.refund(session.budgetDay, session.started, session.reservation ?? SESSION_RESERVE_MS);
    }

    async refund(day, started, reservation) {
      const budget = await this.storage.get("budget");
      if (budget?.day !== day) return;
      const unused = Math.max(0, reservation - (Date.now() - started));
      await this.storage.put("budget", { day, reservedMs: Math.max(0, budget.reservedMs - unused) });
    }

    async open() {
      const day = today();
      const counter = await this.storage.get("budget");
      const reservedMs = counter?.day === day ? (counter.reservedMs ?? counter.starts * SESSION_RESERVE_MS) : 0;
      const reservation = Math.min(SESSION_RESERVE_MS, DAILY_BUDGET_MS - reservedMs);
      if (reservation < 100_000) {
        return reply({ error: "Limite diário da homologação atingido." }, 429);
      }
      const started = Date.now();
      await this.storage.put("budget", { day, reservedMs: reservedMs + reservation });
      const browser = await driver.launch(this.binding);
      try {
        const page = await browser.newPage();
        await page.setViewport(VIEWPORT);
        await page.goto(ALPACA_LOGIN, { waitUntil: "domcontentloaded", timeout: 15_000 });
        await page.waitForSelector('input[type="password"]', { timeout: 15_000 });
        if (!alpacaUrl(page.url())) throw new Error("Unexpected Alpaca login origin");
        const session = {
          id: crypto.randomUUID(), browserId: browser.sessionId(), targetId: page.target()._targetId,
          mode: "aion", revision: 0,
          expires: Math.min(Date.now() + SESSION_MS, started + reservation - 60_000), userLease: null,
          started, budgetDay: day, reservation,
        };
        if (!session.targetId) throw new Error("Alpaca browser did not expose a page target");
        await this.storage.setAlarm(session.expires);
        await this.storage.put("session", session);
        await browser.disconnect();
        return reply(publicSession(session), 201);
      } catch {
        const closed = await browser.close().then(() => true, () => false);
        if (closed) await this.refund(day, started, reservation);
        return reply({ error: "O formulário de login da Alpaca não terminou de abrir no navegador remoto." }, 502);
      }
    }

    async handle(action, request) {
      let session = await this.storage.get("session");
      if (session?.expires <= Date.now()) {
        await this.end(session);
        session = null;
      }
      if (action === "session") return reply({ session: session ? publicSession(session) : null });
      if (action === "open") return session ? reply(publicSession(session)) : this.open();
      if (!session) return reply({ error: "A janela está encerrada. Abra outra sessão." }, 410);
      if (request.headers.get("X-Aion-Session") !== session.id) return reply({ error: "A janela mudou." }, 409);
      if (action === "close") {
        await this.end(session);
        return reply({ closed: true });
      }
      if (action === "frame") return this.withPage(session, async page => {
        if (!alpacaUrl(page.url())) return reply({ error: "A janela saiu da Alpaca." }, 409);
        const bytes = await page.screenshot({ type: "jpeg", quality: 60 });
        return new Response(new Uint8Array(bytes), {
          headers: {
            "Content-Type": "image/jpeg", "Cache-Control": "no-store",
            "X-Aion-Control": session.mode, "X-Aion-Revision": String(session.revision),
          },
        });
      });

      const raw = await request.text();
      if (raw.length > 12_000) return reply({ error: "Comando muito grande." }, 413);
      let data;
      try { data = JSON.parse(raw); } catch { return reply({ error: "Comando inválido." }, 400); }
      if (!data || data.revision !== session.revision) return reply({ error: "O controle mudou." }, 409);

      if (action === "control") {
        if (data.mode === "user" && session.mode === "aion") {
          const userLease = crypto.randomUUID();
          session = { ...session, mode: "user", userLease, revision: session.revision + 1 };
          await this.storage.put("session", session);
          return reply({ ...publicSession(session), userLease });
        }
        if (data.mode !== "aion" || session.mode !== "user" || data.userLease !== session.userLease) {
          return reply({ error: "Esta aba não detém o controle manual." }, 409);
        }
        session = { ...session, mode: "aion", userLease: null, revision: session.revision + 1 };
        await this.storage.put("session", session);
        const reading = await this.withPage(session, snapshot).catch(() => null);
        if (reading instanceof Response) return reading;
        return reply({ ...publicSession(session), reading });
      }

      if (action === "read") {
        if (session.mode !== "aion") return reply({ error: "Leitura pausada durante o controle manual." }, 409);
        return this.withPage(session, async page => reply(await snapshot(page)));
      }
      if (session.mode !== "user" || data.userLease !== session.userLease) {
        return reply({ error: "Assuma o controle nesta aba para enviar comandos." }, 409);
      }
      return this.withPage(session, page => this.input(page, data));
    }

    async input(page, data) {
      if (!alpacaUrl(page.url())) return reply({ error: "A janela saiu da Alpaca." }, 409);
      const point = Number.isFinite(data.x) && data.x >= 0 && data.x < VIEWPORT.width &&
        Number.isFinite(data.y) && data.y >= 0 && data.y < VIEWPORT.height;
      if (data.type === "click" && point) await page.mouse.click(data.x, data.y);
      else if (data.type === "wheel" && point && Number.isFinite(data.deltaY)) {
        await page.mouse.move(data.x, data.y);
        await page.mouse.wheel({ deltaY: Math.max(-1200, Math.min(1200, data.deltaY)) });
      } else if (data.type === "key" && ALLOWED_KEYS.has(data.key)) {
        await page.keyboard.press(data.shift && data.key === "Tab" ? "Shift+Tab" : data.key);
      } else if (data.type === "text" && typeof data.text === "string" && data.text.length && data.text.length <= 1000) {
        await page.keyboard.sendCharacter(data.text);
      } else return reply({ error: "Comando inválido." }, 400);
      return reply({ ok: true });
    }

    async withPage(session, act) {
      let browser;
      try {
        browser = await driver.connect(this.binding, session.browserId);
      } catch {
        await this.storage.delete("session");
        return reply({ error: "O navegador remoto encerrou. Abra outra sessão." }, 410);
      }
      try {
        const target = browser.targets().find(candidate => candidate._targetId === session.targetId);
        const page = await target?.page();
        if (!page) {
          await this.storage.delete("session");
          return reply({ error: "A aba da Alpaca encerrou." }, 410);
        }
        await page.setViewport(VIEWPORT);
        return await act(page);
      } finally {
        browser.disconnect();
      }
    }
  };
}
