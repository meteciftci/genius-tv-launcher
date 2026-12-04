package dev.evim.tv.data

import android.content.Context
import android.content.res.Configuration
import android.text.TextUtils
import dev.evim.tv.BuildConfig
import dev.evim.tv.R
import org.json.JSONObject
import java.util.Locale

/** Telefonda açılan kumanda sayfası. Dışarıdan hiçbir şey yüklemez; dil telefon tarayıcısının diline göre. */
internal object RemotePage {
    fun html(context: Context, turkish: Boolean): String {
        val lang = if (turkish) "tr" else "en"
        val config = Configuration(context.resources.configuration).apply { setLocale(Locale.forLanguageTag(lang)) }
        val localized = context.createConfigurationContext(config)
        fun label(id: Int) = TextUtils.htmlEncode(localized.getString(id))

        val strings = JSONObject()
            .put("error", localized.getString(R.string.remote_page_error))
            .put("locked", localized.getString(R.string.remote_page_locked))
            .put("bad_url", localized.getString(R.string.remote_page_bad_url))
            .put("no_url_handler", localized.getString(R.string.remote_page_no_url_handler))
            .put("app_unavailable", localized.getString(R.string.remote_page_app_unavailable))
        val homeSection = if (BuildConfig.SMART_HOME) {
            strings
                .put("on", localized.getString(R.string.relay_on))
                .put("off", localized.getString(R.string.relay_off))
                .put("unreachable", localized.getString(R.string.home_unreachable))
                .put("no_relays", localized.getString(R.string.remote_page_no_relays))
                .put("relay_unavailable", localized.getString(R.string.remote_page_relay_unavailable))
            """
  <section aria-labelledby="home-title">
    <h2 id="home-title">${label(R.string.smart_home_title)}</h2>
    <div id="relays" class="list"></div>
  </section>"""
        } else ""
        val scriptStrings = strings.toString().replace("<", "\u003c")
        return """<!doctype html>
<html lang="$lang">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1, user-scalable=no">
<title>${label(R.string.remote_page_title)}</title>
<style>
  :root { color-scheme: dark; }
  * { box-sizing: border-box; -webkit-tap-highlight-color: transparent; user-select: none; }
  body { margin: 0; padding: 18px 16px 28px; background: #0b0b0f; color: #fff; font: 16px/1.3 system-ui, -apple-system, sans-serif; }
  main { max-width: 360px; margin: 0 auto; }
  button { border: 0; color: #fff; background: rgba(255,255,255,.09); border-radius: 16px; font: inherit; font-weight: 600; height: 56px; touch-action: manipulation; }
  button:active { background: rgba(122,162,255,.35); }
  .pad { display: grid; grid-template-columns: repeat(3, 1fr); gap: 8px; margin: 6px 0 14px; }
  .pad button { height: 68px; font-size: 26px; }
  .ok { background: #7aa2ff; color: #0b0b0f; font-size: 17px !important; }
  .ok:active { background: #a6c0ff; }
  .row { display: grid; grid-template-columns: repeat(3, 1fr); gap: 8px; margin-bottom: 8px; }
  .row.two { grid-template-columns: repeat(2, 1fr); }
  .text { display: flex; gap: 8px; margin-top: 18px; }
  input { flex: 1; min-width: 0; height: 56px; border-radius: 16px; border: 1px solid rgba(255,255,255,.18); background: rgba(255,255,255,.06); color: #fff; padding: 0 14px; font: inherit; user-select: text; }
  .text button { background: #7aa2ff; color: #0b0b0f; padding: 0 18px; }
  section { margin-top: 26px; }
  h2 { font-size: 17px; margin: 0 0 10px; }
  section .text { margin: 0; }
  .list { display: grid; gap: 8px; }
  .list button { height: auto; min-height: 44px; padding: 10px 14px; overflow-wrap: anywhere; }
  .app, .device { display: flex; align-items: center; justify-content: space-between; gap: 8px; text-align: start; }
  .device { background: rgba(255,255,255,.06); border-radius: 16px; padding: 8px 10px 8px 14px; }
  .device > div:first-child { min-width: 0; overflow-wrap: anywhere; }
  .actions { display: flex; gap: 6px; }
  .status { display: block; color: #b8bbc8; font-size: 13px; }
  button:disabled { opacity: .7; }
  .actions button[aria-pressed="true"] { background: #7aa2ff; color: #0b0b0f; }
  .note { position: fixed; left: 50%; bottom: 12px; transform: translateX(-50%); width: min(360px, calc(100% - 32px));
          color: #fbbf24; background: #25232b; font-size: 14px; padding: 12px 14px; border-radius: 12px; text-align: center; }
</style>
</head>
<body>
<main>
  <div class="pad">
    <span></span><button data-k="up" data-hold>&#9650;</button><span></span>
    <button data-k="left" data-hold>&#9664;</button><button data-k="ok" class="ok">OK</button><button data-k="right" data-hold>&#9654;</button>
    <span></span><button data-k="down" data-hold>&#9660;</button><span></span>
  </div>
  <div class="row">
    <button data-k="back">&#8592;</button><button data-k="home">&#8962;</button><button data-k="play">&#9199;</button>
  </div>
  <div class="row">
    <button data-k="voldown" data-hold>&#128265; &minus;</button><button data-k="mute">&#128263;</button><button data-k="volup" data-hold>&#128266; +</button>
  </div>
  <form class="text" id="form">
    <input id="text" type="text" autocomplete="off" autocapitalize="off" placeholder="${label(R.string.remote_page_text_placeholder)}">
    <button type="submit">${label(R.string.remote_page_type)}</button>
    <button type="button" id="keys" style="background:rgba(255,255,255,.12);color:#fff;padding:0 14px">${label(R.string.remote_page_keys)}</button>
  </form>
  <div class="row two" style="margin-top:8px">
    <button data-k="delete" data-hold>&#9003;</button><button data-k="enter">&#8629;</button>
  </div>
  <section aria-labelledby="url-title">
    <h2 id="url-title">${label(R.string.remote_page_send_title)}</h2>
    <form id="send-url" class="text">
      <input id="url" type="text" inputmode="url" autocomplete="off" autocapitalize="off" spellcheck="false"
        aria-label="${label(R.string.remote_page_url_label)}" placeholder="https://" required>
      <button type="submit">${label(R.string.remote_page_send)}</button>
    </form>
  </section>
  <section aria-labelledby="apps-title">
    <h2 id="apps-title">${label(R.string.apps_title)}</h2>
    <div id="apps" class="list"></div>
  </section>$homeSection
  <div class="note" id="note" role="status" hidden></div>
</main>
<script>
const T = $scriptStrings;
const note = document.getElementById("note");
const base = new URL(location.pathname.replace(/\/?$/, "/"), location.origin);
function showError(message) {
  note.textContent = message;
  note.hidden = !message;
}
async function post(path, body) {
  try {
    const response = await fetch(new URL(path, base), { method: "POST", body });
    showError(response.ok ? "" : (T[await response.text()] || T.error));
    return response.ok;
  } catch {
    showError(T.error);
    return false;
  }
}
document.querySelectorAll("button[data-k]").forEach(b => {
  const send = () => { post("key?k=" + b.dataset.k); if (navigator.vibrate) navigator.vibrate(8); };
  let timer = null, again = null;
  const stop = () => { clearTimeout(timer); clearInterval(again); };
  b.addEventListener("pointerdown", e => {
    e.preventDefault();
    send();
    if (b.hasAttribute("data-hold")) timer = setTimeout(() => { again = setInterval(send, 140); }, 450);
  });
  ["pointerup", "pointerleave", "pointercancel"].forEach(ev => b.addEventListener(ev, stop));
  b.addEventListener("contextmenu", e => e.preventDefault());
});
document.getElementById("keys").addEventListener("click", () => {
  const input = document.getElementById("text");
  if (input.value) post("text?mode=keys", input.value).then(ok => { if (ok) input.value = ""; });
});
document.getElementById("form").addEventListener("submit", e => {
  e.preventDefault();
  const input = document.getElementById("text");
  if (!input.value) return;
  post("text", input.value).then(ok => { if (ok) input.value = ""; });
});
document.getElementById("send-url").addEventListener("submit", async e => {
  e.preventDefault();
  const input = document.getElementById("url");
  const value = input.value.trim();
  let url;
  try {
    url = new URL(value).href;
  } catch {
    showError(T.bad_url);
    return;
  }
  if (await post("url", url) && input.value.trim() === value) input.value = "";
});

const appList = document.getElementById("apps");
const relayList = document.getElementById("relays");
const pendingRelays = new Set();
let renderedApps, renderedRelays, stateRequest = 0;

function element(tag, text, className) {
  const node = document.createElement(tag);
  if (text) node.textContent = text;
  if (className) node.className = className;
  return node;
}

function renderApps(apps) {
  appList.replaceChildren(...apps.map(app => {
    const button = element("button", "", "app");
    button.append(element("span", app.name));
    button.disabled = app.locked;
    if (app.locked) button.append(element("span", T.locked, "status"));
    else button.addEventListener("click", () => post("app", app.id));
    return button;
  }));
}

function renderRelays(relays) {
  relayList.replaceChildren(...relays.map(relay => {
    const row = element("div", "", "device");
    const name = element("div", relay.name);
    name.append(element("span", relay.reachable ? (relay.on ? T.on : T.off) : T.unreachable, "status"));
    const actions = element("div", "", "actions");
    for (const on of [true, false]) {
      const button = element("button", on ? T.on : T.off);
      button.setAttribute("aria-pressed", relay.reachable && relay.on === on);
      button.disabled = pendingRelays.has(relay.id);
      button.addEventListener("click", async () => {
        pendingRelays.add(relay.id);
        for (const control of actions.children) control.disabled = true;
        await post(on ? "relay?on=1" : "relay?on=0", relay.id);
        pendingRelays.delete(relay.id);
        for (const control of actions.children) control.disabled = false;
        renderedRelays = undefined;
        refreshState();
      });
      actions.append(button);
    }
    row.append(name, actions);
    return row;
  }));
  if (!relays.length) relayList.append(element("div", T.no_relays, "status"));
}

async function refreshState() {
  const id = ++stateRequest;
  try {
    const response = await fetch(new URL("state", base));
    if (!response.ok) throw new Error();
    const state = await response.json();
    if (id !== stateRequest) return;
    const apps = JSON.stringify(state.apps);
    if (apps !== renderedApps) {
      renderApps(state.apps);
      renderedApps = apps;
    }
    if (relayList) {
      const relays = JSON.stringify([state.relays, Array.from(pendingRelays)]);
      if (relays !== renderedRelays) {
        renderRelays(state.relays);
        renderedRelays = relays;
      }
    }
  } catch {
    if (id === stateRequest && renderedApps === undefined) showError(T.error);
  }
}

refreshState();
setInterval(() => { if (!document.hidden) refreshState(); }, 5000);
document.addEventListener("visibilitychange", () => { if (!document.hidden) refreshState(); });
</script>
</body>
</html>"""
    }
}
