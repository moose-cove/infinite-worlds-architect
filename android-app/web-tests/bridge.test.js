// Runs iw-bridge.js against the demo play screen in Chromium.
//   node --test android-app/web-tests/*.test.js    (needs Playwright with a Chromium)
const test = require("node:test");
const assert = require("node:assert/strict");
const path = require("node:path");
const { chromium } = require("playwright");

const ASSETS = path.join(__dirname, "../app/src/main/assets");
let browser;
test.before(async () => { browser = await chromium.launch(); });
test.after(async () => { await browser.close(); });

async function open() {
  const page = await browser.newPage({ viewport: { width: 400, height: 800 } });
  await page.addInitScript(() => {
    window.posted = [];
    window.iwVoiceHost = { postMessage: (m) => window.posted.push(JSON.parse(m)) };
  });
  await page.addInitScript({ path: path.join(ASSETS, "iw-bridge.js") });
  await page.goto("file://" + path.join(ASSETS, "demo/index.html"));
  return page;
}
const call = (page, fn, ...args) =>
  page.evaluate(([f, a]) => window.iwVoice[f](...a), [fn, args]);
const turns = (page) => page.evaluate(() => window.posted);
const waitTurns = (page, n) =>
  page.waitForFunction((k) => window.posted.length >= k, n, { timeout: 15000 });

test("dictated phrases are joined, capitalised and announced to the page", async () => {
  const page = await open();
  await page.evaluate(() => {
    window.events = [];
    for (const t of ["input", "change"]) {
      document.getElementById("box").addEventListener(t, () => window.events.push(t));
    }
  });
  await call(page, "insert", "i open the door.");
  await call(page, "insert", "then I listen");
  const r = await call(page, "insert", ", quietly");
  assert.deepEqual(r, { ok: true, text: "I open the door. Then I listen, quietly" });
  assert.equal(await page.inputValue("#box"), r.text);
  assert.ok((await page.evaluate(() => window.events)).includes("input"));
});

test("text goes in at the caret of a focused field", async () => {
  const page = await open();
  await page.fill("#box", "I walk home");
  await page.evaluate(() => document.getElementById("box").setSelectionRange(6, 6));
  await call(page, "insert", "slowly");
  assert.equal(await page.inputValue("#box"), "I walk slowly home");
});

test("never writes into a password field", async () => {
  const page = await open();
  await page.evaluate(() => {
    document.getElementById("appGoesHere").innerHTML = '<input type="password" id="pw">';
    document.getElementById("pw").focus();
  });
  assert.deepEqual(await call(page, "insert", "secret"), { ok: false, reason: "no-field" });
  assert.equal(await page.inputValue("#pw"), "");
});

test("scratch undoes phrases but never overwrites hand edits", async () => {
  const page = await open();
  await call(page, "insert", "one");
  await call(page, "insert", "two");
  assert.equal((await call(page, "scratch")).text, "One");
  await page.fill("#box", "typed by hand");
  assert.deepEqual(await call(page, "scratch"), { ok: false, reason: "changed" });
  assert.equal(await page.inputValue("#box"), "typed by hand");
});

test("choosing an option fills the box without spending a turn", async () => {
  const page = await open();
  const r = await call(page, "option", 2);
  assert.equal(r.text, "Climb to the lamp room");
  assert.equal(await page.evaluate(() => window.demoActions), undefined);
  assert.deepEqual(await call(page, "option", 9), { ok: false, reason: "no-option", count: 3 });
});

test("submit refuses when empty, busy or behind a dialog, and otherwise sends once", async () => {
  const page = await open();
  assert.equal((await call(page, "submit")).reason, "empty");
  await call(page, "insert", "wait");
  await page.evaluate(() => { document.getElementById("alert").style.display = "block"; });
  assert.equal((await call(page, "submit")).reason, "dialog");
  assert.equal((await call(page, "insert", "x")).reason, "dialog");
  await page.click("#ok");
  assert.equal((await call(page, "submit")).ok, true);
  assert.equal((await call(page, "submit")).reason, "busy");
  assert.deepEqual(await page.evaluate(() => window.demoActions), ["Wait"]);
});

test("story text leaves out notices, controls, the header line and spoiler panels", async () => {
  const page = await open();
  await page.click("#items-toggle");
  const s = await call(page, "state");
  assert.match(s.story, /^Rain drums .* for three nights, and/);
  assert.match(s.story, /glad about it\.$/);
  assert.equal(s.options.length, 3);
});

test("announces the opening turn once, then each finished turn, but not a panel toggle", async () => {
  const page = await open();
  await waitTurns(page, 1);
  assert.match((await turns(page))[0].text, /^Rain drums/);
  await page.click("#items-toggle");
  await page.evaluate(() => {
    document.getElementById("story").insertAdjacentHTML("beforeend", "<p>Character details</p>");
  });
  await page.waitForTimeout(4500);
  assert.equal((await turns(page)).length, 1);
  await call(page, "insert", "I ask her");
  await call(page, "submit");
  await waitTurns(page, 2);
  const t = (await turns(page))[1];
  assert.match(t.text, /Maren pulls her shawl tight/);
  assert.doesNotMatch(t.text, /Rain drums|I ask her/);
  assert.deepEqual(t.options, ["Close the door and bar it", "Call up the stairs"]);
});
