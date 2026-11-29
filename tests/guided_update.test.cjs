"use strict";
const test = require("node:test");
const assert = require("node:assert/strict");
const vm = require("node:vm");
const fs = require("node:fs");
const path = require("node:path");

const script = fs.readFileSync(path.join(__dirname, "../static/guided_update.js"), "utf8");
const html = fs.readFileSync(path.join(__dirname, "../static/activity.html"), "utf8");
const ids = [...html.matchAll(/id="([^"]+)"/g)].map(m => m[1]);

class Element {
  constructor(id) {
    this.id = id; this.value = ""; this.textContent = ""; this.disabled = false;
    this.hidden = false; this.children = []; this.events = {};
  }
  focus() { this.focused = true; }
  addEventListener(name, fn) { this.events[name] = fn; }
  trigger(name) { return this.events[name]?.(); }
  appendChild(child) { this.children.push(child); return child; }
  replaceChildren(...children) { this.children = children; }
}

function boot({authorize = true, confirm = true, request = null, browser = {}} = {}) {
  let permitted = authorize;
  let confirmations = confirm;
  let submitted = 0;
  const calls = [];
  const elMap = new Map(ids.map(id => [id, new Element(id)]));
  const el = id => {
    if (!elMap.has(id)) throw Error("Missing DOM element " + id);
    return elMap.get(id);
  };
  el("guideLanguage").value = "hi-IN";
  const window = {
    confirm: () => confirmations,
    crypto: {randomUUID: () => "344b3304-8ad0-4eef-9813-012d6e737876"},
    ...browser
  };
  const document = {getElementById:el,createElement: tag => new Element(tag)};
  vm.runInNewContext(script,{window,document,Date,String,Object,Array,RegExp,Number});
  const guide = window.GuidedUpdate.create({
    canSubmit: () => permitted,
    request: async payload => {
      calls.push(payload);
      if (request) return request(payload);
      return {status: "pending_review", submission_id: "submission-test-uuid"};
    },
    onSubmitted: async () => {submitted++;}
  });
  return {el,guide,calls,get submitted(){return submitted;},
    authorize: value => {permitted=value; guide.updateAuthorization();},
    confirm: value => {confirmations=value;}};
}
function step(app, answer) {
  app.el("guideAnswer").value = answer;
  return app.el("guideNext").trigger("click");
}
function reachReview(app, field="Next Action", value="Send offer") {
  app.el("guideStart").trigger("click");
  step(app, "P-001");
  step(app, "Client meeting with procurement team");
  app.el("guideField").value = field;
  app.el("guideNext").trigger("click");
  step(app,value);
  assert.equal(app.el("guideReview").hidden,false);
}
function summaryText(app) {
  return app.el("guideSummary").children
    .flatMap(row => row.children.map(child => child.textContent)).join(" ");
}

test("Hindi guided prompts and authorized submission require explicit confirmation", async() => {
  const app=boot();
  assert.match(app.el("guidePrompt").textContent,/मैं/);
  app.el("guideStart").trigger("click");
  assert.match(app.el("guidePrompt").textContent,/Project ID/);
  step(app,"P-001");
  assert.match(app.el("guidePrompt").textContent,/क्या हुआ/);
  step(app,"Client meeting with procurement team");
  assert.match(app.el("guidePrompt").textContent,/फ़ील्ड/);
  app.el("guideField").value="Next Action";
  app.el("guideNext").trigger("click");
  step(app,"Send offer");
  assert.match(summaryText(app),/P-001/);
  assert.match(summaryText(app),/Send offer/);
  app.confirm(false);
  await app.el("guideConfirm").trigger("click");
  assert.equal(app.calls.length,0);
  app.confirm(true);
  await app.el("guideConfirm").trigger("click");
  assert.equal(app.calls.length,1);
  assert.equal(app.calls[0].project_id,"P-001");
  assert.equal(app.calls[0].transcript,"Client meeting with procurement team");
  assert.equal(app.calls[0].changes["Next Action"],"Send offer");
  assert.equal(app.calls[0].idempotency_key,"344b3304-8ad0-4eef-9813-012d6e737876");
  assert.match(app.el("guideStatus").textContent,/submission-test-uuid/);
  assert.equal(app.submitted,1);
  await app.el("guideConfirm").trigger("click");
  assert.equal(app.calls.length,1);
});

test("unauthorized users can draft but never post to PostgreSQL", async() => {
  const app=boot({authorize:false});
  reachReview(app);
  assert.equal(app.el("guideConfirm").disabled,true);
  await app.el("guideConfirm").trigger("click");
  assert.equal(app.calls.length,0);
  app.authorize(true);
  assert.equal(app.el("guideConfirm").disabled,false);
});

test("multiple proposals and edits are reviewed before a single POST", async() => {
  const app=boot();
  reachReview(app);
  app.el("guideAdd").trigger("click");
  app.el("guideField").value="Current Stage";
  app.el("guideNext").trigger("click");
  step(app,"Proposal");
  assert.match(summaryText(app),/Proposal/);
  assert.match(summaryText(app),/Send offer/);
  app.el("guideAdd").trigger("click");
  app.el("guideField").value="Next Action";
  app.el("guideNext").trigger("click");
  step(app,"Send revised offer");
  assert.doesNotMatch(summaryText(app),/Next Action Send offer\b/);
  await app.el("guideConfirm").trigger("click");
  assert.equal(app.calls[0].changes["Current Stage"],"Proposal");
  assert.equal(app.calls[0].changes["Next Action"],"Send revised offer");
  assert.equal(app.calls.length,1);
});

test("invalid dates and empty inputs cannot reach confirmation", () => {
  const app=boot();
  app.el("guideStart").trigger("click");
  step(app,"");
  assert.match(app.el("guideStatus").textContent,/जानकारी/);
  step(app,"P-001");
  step(app,"Meeting");
  app.el("guideField").value="Next Due Date";
  app.el("guideNext").trigger("click");
  step(app,"31/02/2026");
  assert.equal(app.el("guideReview").hidden,true);
  assert.match(app.el("guideStatus").textContent,/DD\/MM\/YYYY/);
  step(app,"2026-12-14");
  assert.equal(app.el("guideReview").hidden,false);
  assert.match(summaryText(app),/14\/12\/2026/);
});

test("network uncertainty retains the same idempotency key on retry", async() => {
  let tries=0;
  const app=boot({request:async () => {
    tries++;
    if (tries===1) throw Error("Network timeout");
    return {status:"pending_review",submission_id:"confirmed"};
  }});
  reachReview(app);
  await app.el("guideConfirm").trigger("click");
  assert.match(app.el("guideStatus").textContent,/अनुरोध की पुष्टि नहीं हुई/);
  await app.el("guideConfirm").trigger("click");
  assert.equal(app.calls.length,2);
  assert.equal(app.calls[0].idempotency_key, app.calls[1].idempotency_key);
  assert.equal(app.submitted,1);
});

test("session reset clears all confidential content from the guided draft", () => {
  const app=boot();
  reachReview(app);
  app.guide.reset();
  assert.equal(app.el("guideStart").disabled,false);
  assert.equal(app.el("guideReview").hidden,true);
  assert.equal(app.el("guideAnswer").value,"");
  assert.equal(app.el("guideSummary").children.length,0); 
});

test("speech recognition fallback never submits and typed answer remains supported", () => {
  const app=boot();
  app.el("guideStart").trigger("click");
  app.el("guideMic").trigger("click");
  assert.match(app.el("guideStatus").textContent,/Windows \+ H/);
  step(app,"P-001");
  assert.match(app.el("guidePrompt").textContent,/क्या हुआ/);
  assert.equal(app.calls.length,0);
});

test("only a named female voice is used for optional spoken response", () => {
  const played=[];
  class Utterance {
    constructor(text) {this.text=text;}
  }
  const synth={
    getVoices:()=>[{name:"Google Generic Hindi",lang:"hi-IN"},
      {name:"Microsoft Swara",lang:"hi-IN"}],
    cancel(){},
    speak(u){played.push(u);}
  };
  const app=boot({browser:{speechSynthesis:synth,SpeechSynthesisUtterance:Utterance}});
  app.el("guideSpeak").trigger("click");
  assert.equal(played.length,1);
  assert.equal(played[0].voice.name,"Microsoft Swara");
  assert.match(played[0].text,/मैं/);
  const noVoice=boot({browser:{speechSynthesis:{
    getVoices:()=>[{name:"Generic Hindi",lang:"hi-IN"}],
    cancel(){},speak(){throw Error("Should not speak");}
  },SpeechSynthesisUtterance:Utterance}});
  noVoice.el("guideSpeak").trigger("click");
  assert.match(noVoice.el("guideStatus").textContent,/महिला आवाज़/);
});

test("no direct Sheets call, LLM cost or persistence in the guided module", () => {
  assert.doesNotMatch(script,/localStorage|sessionStorage|indexedDB|sheets\.googleapis\.com/);
  assert.doesNotMatch(script,/\/api\/activity\/requests\/.*\/apply/);
  assert.doesNotMatch(script,/openai\.com|elevenlabs\.io/);
});

test("natural-language Indian/English and Hindi voice dates normalize to DD/MM/YYYY", () => {
  const app = boot();
  // Exercise the same parser via the browser-facing entry point, not a duplicate.
  const samples = [
    ["20 दिसंबर 2026", "20/12/2026"],
    ["reschedule a meeting for 20 December 2026", "20/12/2026"],
    ["२० दिसम्बर २०२६", "20/12/2026"],
    ["twentieth December 2026", "20/12/2026"],
    ["बीस दिसंबर 2026", "20/12/2026"],
    ["December 20, 2026", "20/12/2026"],
    ["20/12/2026", "20/12/2026"],
    ["2026-12-20", "20/12/2026"],
    ["20 12 2026", "20/12/2026"]
  ];
  app.el("guideStart").trigger("click");
  step(app, "P-001");
  step(app, "Meeting rescheduled");
  app.el("guideField").value = "Next Due Date";
  app.el("guideNext").trigger("click");
  for (const [spoken, expected] of samples) {
    step(app, spoken);
    assert.match(summaryText(app), new RegExp(expected.replaceAll("/", "\\/")));
    app.el("guideAdd").trigger("click");
    app.el("guideField").value = "Next Due Date";
    app.el("guideNext").trigger("click");
  }
});

test("multiple or impossible spoken dates cannot be silently submitted", () => {
  const cases = [
    "meeting from 20 December 2026 to 21 December 2026",
    "15-16 December 2026",
    "15 और 16 दिसंबर 2026",
    "31 February 2026",
    "tomorrow",
    "20 December" // No year; do not silently assume.
  ];
  for (const spoken of cases) {
    const app = boot();
    app.el("guideStart").trigger("click");
    step(app, "P-001"); step(app, "Meeting rescheduled");
    app.el("guideField").value = "Next Due Date";
    app.el("guideNext").trigger("click");
    step(app, spoken);
    assert.equal(app.el("guideReview").hidden, true, spoken);
  }
});

test("Start auto-speaks the first question using available female voice", () => {
  const said = [];
  class Utterance { constructor(text) {this.text = text;} }
  const app = boot({browser:{
    SpeechSynthesisUtterance: Utterance,
    speechSynthesis: {
      getVoices: () => [{name:"Microsoft Swara", lang:"hi-IN"}],
      cancel(){}, speak(utterance){said.push(utterance);}
    }
  }});
  assert.equal(said.length, 0); // No autoplay before the Start click.
  app.el("guideStart").trigger("click");
  assert.equal(said.length, 1);
  assert.match(said[0].text, /Project ID/);
  assert.equal(said[0].voice.name, "Microsoft Swara");
  step(app,"P-001");
  assert.equal(said.length, 2);
  assert.match(said[1].text, /क्या हुआ/);
});

test("phone keyboard button focuses native input without starting browser recognition", () => {
  const app = boot();
  app.el("guideStart").trigger("click");
  app.el("guidePhoneMic").trigger("click");
  assert.equal(app.el("guideAnswer").focused, true);
  assert.match(app.el("guideStatus").textContent, /Gboard/);
  assert.equal(app.calls.length, 0);
});
