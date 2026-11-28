"use strict";
const test = require("node:test");
const assert = require("node:assert/strict");
const fs = require("node:fs");
const path = require("node:path");
const vm = require("node:vm");

const dir = path.join(__dirname, "..", "static");
const html = fs.readFileSync(path.join(dir, "activity.html"), "utf8");
const js = fs.readFileSync(path.join(dir, "activity.js"), "utf8");
const ids = [...html.matchAll(/id="([^"]+)"/g)].map(m => m[1]);

class Element {
  constructor(id) { this.id=id; this.value=""; this.textContent="";this.disabled=false;
    this.hidden=false;this.listeners={};this.children=[]; }
  addEventListener(name, fn) {this.listeners[name]=fn;}
  async trigger(name) {return this.listeners[name]?.();}
  dispatchEvent(event) {return this.listeners[event.type]?.();}
  replaceChildren(...nodes) {this.children=nodes;}
  appendChild(el) {this.children.push(el);}
}

function boot({clientId="",enabled=false,speech=null}={}) {
  const elements = new Map(ids.map(id => [id,new Element(id)]));
  const el = id => elements.get(id);
  const calls=[];
  let initialized, renderCount=0;
  const google = {accounts:{id:{
    initialize(x){initialized=x;},
    renderButton(){renderCount++;},
    disableAutoSelect(){}
  }}};
  const window = {google,confirm(){return true;},
                  ...(speech ? {SpeechRecognition:speech} : {})};
  const fetch = async (route, opts) => {
    calls.push({route,opts});
    let status=200, result={status:"ok"};
    if (route==="/api/activity/config") result={
      enabled,google_client_id:clientId,database_configured:false,
      requester_allowlist_configured:false,reviewer_allowlist_configured:false,
      sheets_writes_enabled:false
    };
    else if (route==="/api/activity/identity") result={
      status:"verified",subject:"google-sub-123"
    };
    else if (route==="/api/activity/me"){status=503;result={status:"unavailable"};}
    else throw Error("Unexpected " + route);
    return {ok:status===200,status,
      headers:{get(){return "application/json";}},
      async json(){return result;}};
  };
  const document = {getElementById: el,
    createElement(tag){return new Element(tag);}};
  const context=vm.createContext({window,document,fetch,AbortController,
    setTimeout,clearTimeout,crypto:{randomUUID(){return "uuid";}},
    Event:class Event{constructor(type){this.type=type;}}});
  vm.runInContext(js,context,{filename:"activity.js"});
  return {el,calls,get initialized(){return initialized;},
    get renderCount(){return renderCount;}};
}
async function flush() {
  await new Promise(resolve=>setImmediate(resolve));
}

test("disabled workflow reports missing setup and has no Google widget without client ID", async()=>{
  const app=boot();
  await flush();
  assert.match(app.el("mode").textContent,/disabled/);
  assert.match(app.el("setupHelp").textContent,/ACTIVITY_GOOGLE_CLIENT_ID/);
  assert.match(app.el("setupHelp").textContent,/ACTIVITY_DATABASE_URL/);
  assert.equal(app.renderCount,0);
  assert.equal(app.el("submit").disabled,true);
});

test("Google identity self-enrollment works before activity workflow is enabled",async()=>{
  const app=boot({clientId:"test-public-client"});
  await flush();
  assert.equal(app.renderCount,1);
  assert.equal(app.initialized.client_id,"test-public-client");
  await app.initialized.callback({credential:"signed-in-browser"});
  assert.match(app.el("who").textContent,/google-sub-123/);
  assert.match(app.el("identityHelp").textContent,/allowlist/);
  assert.equal(app.el("submit").disabled,true);
  assert.equal(app.calls.some(x=>x.route==="/api/activity/identity"),true);
  assert.equal(app.calls.some(x=>x.route==="/api/activity/me"),false);
  assert.equal(app.el("signout").disabled,false);
  await app.el("signout").trigger("click");
  assert.equal(app.el("signout").disabled,true);
});

test("unsupported recognition gives actionable Windows dictation fallback",async()=>{
  const app=boot();
  await flush();
  await app.el("dictate").trigger("click");
  assert.match(app.el("speechStatus").textContent,/Windows \+ H/);
});

test("speech network failure identifies service and browser fallback",async()=>{
  class Recognition {
    start(){this.onstart?.();this.onerror?.({error:"network"});this.onend?.();}
    stop(){this.onend?.();}
  }
  const app=boot({speech:Recognition});
  await flush();
  await app.el("dictate").trigger("click");
  assert.match(app.el("speechStatus").textContent,/Brave/);
  assert.match(app.el("speechStatus").textContent,/Chrome/);
  assert.equal(app.el("dictate").textContent,"Dictate (optional)");
});

test("speech success inserts transcribed words without submitting any request",async()=>{
  class Recognition {
    start(){this.onstart?.();
      this.onresult?.({results:[[{transcript:"Follow up with client"}]]});
      this.onend?.();
    }
    stop(){this.onend?.();}
  }
  const app=boot({speech:Recognition});
  await flush();
  await app.el("dictate").trigger("click");
  assert.equal(app.el("activityText").value,"Follow up with client");
  assert.match(app.el("speechStatus").textContent,/inserted/);
  assert.equal(app.calls.filter(x=>x.route==="/api/activity/requests").length,0);
});
