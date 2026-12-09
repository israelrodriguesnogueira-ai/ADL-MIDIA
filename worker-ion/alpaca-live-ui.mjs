export function mountAlpacaLive(painel, credential) {
  const base = "/api/alpaca-live/";
  const section = document.createElement("section");
  section.className = "alpaca-live";
  section.setAttribute("aria-label", "Janela remota da Alpaca");
  section.innerHTML = `
    <div class="alpaca-toolbar">
      <h2>Alpaca Paper</h2>
      <button type="button" data-action="open">Abrir janela</button>
      <button type="button" data-action="control" hidden>Assumir controle</button>
      <button type="button" data-action="read" hidden>Ler tela</button>
      <button type="button" data-action="close" hidden>Fechar janela</button>
    </div>
    <p role="status" class="alpaca-status"></p>
    <img class="alpaca-frame" alt="Tela ao vivo do navegador remoto" draggable="false" hidden>
    <input class="alpaca-keyboard" type="password" autocomplete="off" autocapitalize="off"
      spellcheck="false" aria-label="Teclado da janela remota" placeholder="Digitar na janela remota" hidden>
    <details class="alpaca-reading" hidden><summary>Leitura do Aion</summary><pre></pre></details>
  `;
  painel.prepend(section);
  const open = section.querySelector('[data-action="open"]');
  const control = section.querySelector('[data-action="control"]');
  const read = section.querySelector('[data-action="read"]');
  const close = section.querySelector('[data-action="close"]');
  const status = section.querySelector(".alpaca-status");
  const screen = section.querySelector(".alpaca-frame");
  const reading = section.querySelector(".alpaca-reading");
  const keyboard = section.querySelector(".alpaca-keyboard");
  let session = null;
  let lease = null;
  let frameUrl = null;
  let timer = 0;
  let epoch = 0;
  let busy = false;
  let pendingInput = 0;
  let inputQueue = Promise.resolve();

  function setMessage(text) { status.textContent = text; }

  function update() {
    open.hidden = Boolean(session);
    open.disabled = busy;
    control.hidden = !session;
    close.hidden = !session;
    close.disabled = busy;
    read.hidden = session?.mode !== "aion";
    read.disabled = busy;
    const ownsControl = session?.mode === "user" && Boolean(lease);
    control.disabled = busy || (session?.mode === "user" && !ownsControl);
    control.textContent = ownsControl ? "Devolver ao Aion" :
      session?.mode === "user" ? "Controle manual em outra aba" : "Assumir controle";
    keyboard.hidden = !ownsControl;
    keyboard.disabled = busy;
    screen.tabIndex = ownsControl ? 0 : -1;
    screen.classList.toggle("alpaca-manual", ownsControl);
  }

  async function request(path, data) {
    const headers = { Authorization: "Bearer " + credential };
    if (session) headers["X-Aion-Session"] = session.id;
    if (data !== undefined) headers["Content-Type"] = "application/json";
    const response = await fetch(base + path, {
      method: data === undefined ? "GET" : "POST",
      headers, cache: "no-store",
      body: data === undefined ? undefined : JSON.stringify(data),
    });
    if (response.ok && path === "frame") return {
      image: await response.blob(), mode: response.headers.get("X-Aion-Control"),
      revision: Number(response.headers.get("X-Aion-Revision")),
    };
    if (response.ok) return response.json();
    const payload = await response.json().catch(() => null);
    const error = new Error(payload?.error || "Janela remota indisponível.");
    error.status = response.status;
    throw error;
  }

  function switchSession(next) {
    clearTimeout(timer);
    epoch += 1;
    if (session?.id !== next?.id) {
      lease = null;
      reading.hidden = true;
      reading.querySelector("pre").textContent = "";
    }
    session = next;
    update();
    if (!session) {
      screen.hidden = true;
      screen.removeAttribute("src");
      if (frameUrl) URL.revokeObjectURL(frameUrl);
      frameUrl = null;
      return;
    }
    if (session.mode === "aion") setMessage("Aion no controle · leitura da conta Paper");
    else setMessage(lease ? "Você no controle · clique no visor para usar o teclado" : "Controle manual ativo");
    renderFrame(epoch);
  }

  async function renderFrame(generation) {
    if (!session || epoch !== generation) return;
    try {
      const frame = await request("frame");
      if (epoch !== generation) return;
      if (frame.revision !== session.revision) {
        lease = null;
        switchSession({ ...session, mode: frame.mode, revision: frame.revision });
        return;
      }
      const nextUrl = URL.createObjectURL(frame.image);
      if (frameUrl) URL.revokeObjectURL(frameUrl);
      frameUrl = nextUrl;
      screen.src = nextUrl;
      screen.hidden = false;
    } catch (error) {
      if (epoch !== generation) return;
      if ([401, 403, 409, 410].includes(error.status)) {
        switchSession(null);
        setMessage(error.message);
        return;
      }
      setMessage(error.message);
    }
    if (epoch === generation) timer = setTimeout(() => renderFrame(generation), 800);
  }

  async function run(action) {
    if (busy) return;
    busy = true;
    update();
    try { return await action(); }
    catch (error) {
      if (error.status === 410) switchSession(null);
      setMessage(error.message);
      return null;
    } finally {
      busy = false;
      update();
    }
  }

  function showReading(value) {
    reading.hidden = !value?.paper;
    reading.querySelector("pre").textContent = value?.paper ? value.title + "\n" + value.text : "";
    setMessage(value?.paper ? "Aion no controle · leitura Paper confirmada" :
      "Conta Paper ainda não confirmada. Assuma o controle e abra a conta Paper.");
  }

  function openBrowser() {
    section.scrollIntoView({ block: "nearest" });
    return run(async () => {
      setMessage("Abrindo o navegador remoto…");
      switchSession(await request("open", {}));
      return session;
    });
  }
  open.onclick = openBrowser;
  control.onclick = () => run(async () => {
    const nextMode = session.mode === "user" ? "aion" : "user";
    await inputQueue;
    const next = await request("control", { mode: nextMode, revision: session.revision, userLease: lease });
    lease = next.userLease ?? null;
    switchSession(next);
    if (nextMode === "aion") showReading(next.reading);
    else if (!screen.hidden) screen.focus();
  });
  read.onclick = () => run(async () => showReading(await request("read", { revision: session.revision })));
  close.onclick = () => run(async () => {
    await inputQueue;
    await request("close", {});
    switchSession(null);
    setMessage("Janela encerrada.");
  });

  function sendInput(data) {
    if (!session || !lease || session.mode !== "user" || busy || pendingInput >= 24) return;
    const activeId = session.id;
    const revision = session.revision;
    const userLease = lease;
    pendingInput++;
    inputQueue = inputQueue.then(async () => {
      if (session?.id !== activeId || lease !== userLease) return;
      await request("input", { ...data, revision, userLease });
    }).catch(error => {
      if (error.status === 410) switchSession(null);
      setMessage(error.message);
    }).finally(() => { pendingInput--; });
  }

  function point(event) {
    const box = screen.getBoundingClientRect();
    return {
      x: Math.max(0, Math.min(959, (event.clientX - box.left) * 960 / box.width)),
      y: Math.max(0, Math.min(639, (event.clientY - box.top) * 640 / box.height)),
    };
  }

  screen.addEventListener("click", event => {
    if (!lease) return;
    screen.focus();
    sendInput({ type: "click", ...point(event) });
  });

  screen.addEventListener("wheel", event => {
    if (!lease) return;
    event.preventDefault();
    sendInput({ type: "wheel", ...point(event), deltaY: event.deltaY });
  }, { passive: false });

  screen.addEventListener("keydown", event => {
    if (!lease || event.isComposing || event.ctrlKey || event.metaKey || event.altKey) return;
    const keys = ["Enter", "Tab", "Escape", "Backspace", "Delete", "ArrowLeft", "ArrowRight", "ArrowUp", "ArrowDown", "Home", "End", "PageUp", "PageDown"];
    if ([...event.key].length === 1) sendInput({ type: "text", text: event.key });
    else if (keys.includes(event.key)) sendInput({ type: "key", key: event.key, shift: event.shiftKey });
    else return;
    event.preventDefault();
  });

  keyboard.addEventListener("beforeinput", event => {
    if (event.inputType === "deleteContentBackward") {
      event.preventDefault();
      sendInput({ type: "key", key: "Backspace" });
    }
  });

  keyboard.addEventListener("input", event => {
    if (event.isComposing) return;
    const text = keyboard.value;
    keyboard.value = "";
    if (text) sendInput({ type: "text", text: text.slice(0, 1000) });
  });

  keyboard.addEventListener("compositionend", () => {
    const text = keyboard.value;
    keyboard.value = "";
    if (text) sendInput({ type: "text", text: text.slice(0, 1000) });
  });

  keyboard.addEventListener("keydown", event => {
    if (event.key === "Enter" && !event.isComposing) {
      event.preventDefault();
      sendInput({ type: "key", key: "Enter" });
    }
  });

  screen.addEventListener("paste", event => {
    if (!lease) return;
    const text = event.clipboardData?.getData("text/plain");
    if (text) sendInput({ type: "text", text: text.slice(0, 1000) });
    event.preventDefault();
  });

  request("session").then(data => {
    if (!session && data.session) switchSession(data.session);
  }).catch(error => setMessage(error.message));
  update();
  return openBrowser;
}
