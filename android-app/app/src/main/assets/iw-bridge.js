// Runs inside the Infinite Worlds page (and the bundled demo page). Kotlin calls window.iwVoice.*
// and gets JSON-friendly results back; this script posts "turn" messages through window.iwVoiceHost.
//
// Everything that knows about IW's DOM lives in this file, so when IW changes its layout, fix it
// here. The selectors come from probes/harness/README.md and the play form's layout as served on
// 2026-12-23; android-app/README.md lists them.
(function () {
  "use strict";
  if (window.top !== window || window.iwVoice) return;

  const POLL_MS = 1000;
  const STABLE_POLLS = 3; // same "finished turn" rule as probes/harness/play_probe_d.py
  const TEXT_INPUT_TYPES = ["", "text", "search"]; // never password, email, number...
  const DIALOG = ".modal, [role=dialog], [role=alertdialog], [aria-modal=true]";
  const NOT_STORY =
    "button, a[role=button], [role=menu], [role=grid], header, nav, textarea, input, select, " +
    // "secondary-text" is the status line, the player's own action and captions.
    "label, script, style, noscript, .anvil-role-secondary-text, " + DIALOG;
  const PLAY_HEADER = /, turn \d+$/i;
  // Panels between the story and the suggestions. The last two are spoilers: never read them out.
  const PANEL_TITLES = ["Tracked Items", "Hidden Tracked Items", "Secret Info"];

  const visible = (el) => {
    const style = getComputedStyle(el);
    return el.getClientRects().length > 0 && style.visibility !== "hidden";
  };
  const clean = (s) => (s || "").replace(/\s+/g, " ").trim();

  // Bootstrap modals (.modal) plus IW's newer sheets (role=alertdialog, class wc-modal).
  const dialogOpen = () =>
    [...document.querySelectorAll(DIALOG)].some((m) => visible(m) && clean(m.innerText));

  const buttons = () => [...document.querySelectorAll("button")].filter(visible);
  const takeAction = () => buttons().find((b) => clean(b.innerText) === "Take action") || null;
  const isReady = () => {
    const b = takeAction();
    return !!b && !b.disabled && !dialogOpen();
  };

  // Suggested actions have a right-arrow icon and sit above the action box. "Take action" and
  // "Next turn" have the same icon but come after the box.
  function suggestionButtons() {
    const box = actionBox();
    if (!box) return [];
    return buttons().filter(
      (b) =>
        b.querySelector("i.fa-arrow-right") &&
        !b.closest(DIALOG) &&
        b.compareDocumentPosition(box) & Node.DOCUMENT_POSITION_FOLLOWING
    );
  }

  function actionBox() {
    if (!takeAction() || dialogOpen()) return null;
    return (
      [...document.querySelectorAll("textarea")].find((t) => visible(t) && !t.closest(DIALOG)) ||
      null
    );
  }

  function focusedField() {
    const el = document.activeElement;
    if (!el || !visible(el) || el.disabled || el.readOnly) return null;
    if (el.tagName === "TEXTAREA") return el;
    if (el.tagName === "INPUT" && TEXT_INPUT_TYPES.includes(el.getAttribute("type") || "")) return el;
    return null;
  }

  // Anvil reads the DOM value and reacts to input/change, which is also what makes Playwright's
  // fill() work in the probe harness.
  function setValue(el, value, caret) {
    el.value = value;
    el.setSelectionRange(caret, caret);
    el.dispatchEvent(new Event("input", { bubbles: true }));
    el.dispatchEvent(new Event("change", { bubbles: true }));
    el.scrollTop = el.scrollHeight;
  }

  const history = []; // {el, before, after} for scratch()

  function edit(el, value, caret) {
    history.push({ el, before: el.value, after: value });
    if (history.length > 50) history.shift();
    setValue(el, value, caret);
  }

  // Fit a dictated phrase to the text before it: spacing, and a capital at a sentence start.
  function fit(before, text) {
    const start = /(^|[.!?…]["”’']?|\n)\s*$/.test(before);
    if (start) text = text.replace(/[a-z]/i, (c) => c.toUpperCase());
    const glue = !before || /[\s“(]$/.test(before) || /^[\s.,!?;:…”)]/.test(text) ? "" : " ";
    return glue + text;
  }

  function insert(text) {
    const focused = focusedField();
    const el = focused || actionBox();
    if (!el) return { ok: false, reason: dialogOpen() ? "dialog" : "no-field" };
    const from = focused ? el.selectionStart : el.value.length;
    const to = focused ? el.selectionEnd : el.value.length;
    const before = el.value.slice(0, from);
    const piece = fit(before, text);
    edit(el, before + piece + el.value.slice(to), from + piece.length);
    return { ok: true, text: el.value };
  }

  function scratch() {
    const last = history.pop();
    if (!last) return { ok: false, reason: "nothing-to-undo" };
    if (!last.el.isConnected || last.el.value !== last.after) {
      history.length = 0; // the box was edited by hand or replaced since; don't clobber it
      return { ok: false, reason: "changed" };
    }
    setValue(last.el, last.before, last.before.length);
    return { ok: true, text: last.before };
  }

  function clear() {
    const el = focusedField() || actionBox();
    if (!el) return { ok: false, reason: "no-field" };
    edit(el, "", 0);
    return { ok: true, text: "" };
  }

  // Puts the suggestion's text in the box, as a first tap on it does. A second tap would play the
  // turn, so this never presses the button: nothing is spent until the player sends it.
  function option(n) {
    const list = suggestionButtons();
    const el = actionBox();
    if (!el) return { ok: false, reason: dialogOpen() ? "dialog" : "no-field" };
    if (n < 1 || n > list.length) return { ok: false, reason: "no-option", count: list.length };
    const text = clean(list[n - 1].innerText);
    edit(el, text, text.length);
    return { ok: true, text };
  }

  function submit() {
    if (dialogOpen()) return { ok: false, reason: "dialog" };
    const el = actionBox();
    if (!el) return { ok: false, reason: "no-field" };
    if (!clean(el.value)) return { ok: false, reason: "empty" };
    if (!isReady()) return { ok: false, reason: "busy" };
    const text = el.value;
    history.length = 0;
    el.blur();
    takeAction().click();
    return { ok: true, text };
  }

  // ------------------------------------------------------------------ reading the story

  // Story text = visible text after the "<world> - <character>, Turn N" header that is not a
  // control, up to the first panel, the suggestions or the action box, whichever comes first.
  function storyBlocks() {
    if (!takeAction()) return [];
    const root = document.querySelector("#appGoesHere") || document.body;
    const stop = suggestionButtons()[0] || actionBox() || takeAction();
    const blocks = [];
    let lastBlock = null;
    const walker = document.createTreeWalker(root, NodeFilter.SHOW_TEXT);
    for (let node = walker.nextNode(); node; node = walker.nextNode()) {
      if (stop.compareDocumentPosition(node) & Node.DOCUMENT_POSITION_FOLLOWING) break;
      const parent = node.parentElement;
      const text = node.nodeValue;
      if (!text.trim() || !parent || parent.closest(NOT_STORY) || !visible(parent)) continue;
      const line = clean(text);
      if (PANEL_TITLES.includes(line)) break;
      let block = parent;
      while (block !== root && getComputedStyle(block).display.startsWith("inline")) {
        block = block.parentElement;
      }
      if (block === lastBlock) blocks[blocks.length - 1] += text;
      else blocks.push(text);
      lastBlock = block;
    }
    const lines = blocks.map(clean).filter((b) => b && !/^Or type any action/i.test(b));
    return lines.slice(lines.findIndex((b) => PLAY_HEADER.test(b)) + 1);
  }

  const state = () => ({
    ready: isReady(),
    dialog: dialogOpen(),
    story: storyBlocks().join("\n"),
    options: suggestionButtons().map((b) => clean(b.innerText)),
    box: (actionBox() || { value: "" }).value,
  });

  // A new turn = the page went busy (or an action was clicked), and then the story is different,
  // unchanged for STABLE_POLLS polls, and Take action is back. Merely opening a panel is not one.
  let settled = null; // blocks of the last finished turn
  let candidate = null;
  let stable = 0;
  let acted = false;

  document.addEventListener(
    "click",
    (e) => {
      const b = e.target.closest && e.target.closest("button");
      if (b && (b === takeAction() || suggestionButtons().includes(b))) acted = true;
    },
    true
  );

  function poll() {
    if (!isReady()) {
      if (!dialogOpen()) acted = true;
      candidate = null;
      return;
    }
    const blocks = storyBlocks();
    const key = blocks.join("\n");
    stable = key === candidate ? stable + 1 : 1;
    candidate = key;
    if (!key || stable < STABLE_POLLS) return;
    const previous = settled;
    if (previous && previous.join("\n") === key) return;
    if (previous && !acted) return;
    settled = blocks;
    acted = false;
    const fresh = previous ? blocks.filter((b) => !previous.includes(b)) : blocks;
    if (!fresh.length) return;
    post({
      type: "turn",
      text: fresh.join("\n"),
      options: suggestionButtons().map((b) => clean(b.innerText)),
    });
  }

  function post(message) {
    if (window.iwVoiceHost) window.iwVoiceHost.postMessage(JSON.stringify(message));
  }

  setInterval(poll, POLL_MS);
  window.iwVoice = { insert, scratch, clear, option, submit, state };
})();
