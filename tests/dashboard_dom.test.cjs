"use strict";
const test = require("node:test");
const assert = require("node:assert/strict");
const fs = require("node:fs");
const path = require("node:path");
const vm = require("node:vm");

const root = path.join(__dirname, "..");
const html = fs.readFileSync(path.join(root, "static/dashboard.html"), "utf8");
const helperJS = fs.readFileSync(path.join(root, "static/dashboard_helpers.js"), "utf8");
const appJS = fs.readFileSync(path.join(root, "static/dashboard.js"), "utf8");
const ids = Array.from(html.matchAll(/id="([^"]+)"/g), match => match[1]);

class Element {
  constructor(id="") {
    this.id = id; this.value = ""; this.disabled = false; this.hidden = false;
    this.textContent = ""; this.children = []; this.listeners = {};
  }
  addEventListener(name, handler) { this.listeners[name] = handler; }
  async trigger(name) { return this.listeners[name] ? this.listeners[name]() : undefined; }
  appendChild(child) { this.children.push(child); return child; }
  replaceChildren(...children) { this.children = children; }
  remove() { this.removed = true; }
  click() { this.clicked = true; }
}

function makeProject(id) {
  return {"Project ID":String(id), "Client":"Client " + String(id).padStart(3,"0"),
    "Project Name":"Project " + id, Location: id === 7 ? "Pithampur" : "Indore",
    "Current Stage": id % 2 ? "Civil" : "Design",
    "Opportunity Status": id % 2 ? "Open" : "Won",
    Owner: id % 2 ? "Asha" : "Ravi",
    "Next Action":"Call client", "Next Due Date": id % 2 ? "10/12/2026" : "02/12/2026",
    "Last Updated":"29/11/2026", "Order Value INR":"1.5 CR"};
}
function boot({badOperations=false} = {}) {
  const elements = new Map(ids.map(id => [id, new Element(id)]));
  const calls = []; const projects = Array.from({length:53}, (_,i) => makeProject(i+1));
  const mockData = (pathname, options) => {
    if (pathname.startsWith("/api/projects?")) {
      const url = new URL(pathname,"https://fake.example");
      const offset = Number(url.searchParams.get("offset") || 0);
      const limit = Number(url.searchParams.get("limit") || 50);
      return {status:"ok",total:53,projects:projects.slice(offset,offset+limit)};
    }
    if (pathname === "/api/dashboard") return {
      status:"ok", total_projects:53,overdue_count:0,due_today_count:0,upcoming_count:53,
      by_stage:{Civil:27,Design:26}, overdue:[],due_today:[],
      upcoming:[{client:"Client 001",project_name:"Project 1",
        next_action:"Call client",next_due_date:"10/12/2026"}]
    };
    if (pathname.startsWith("/api/activities?")) {
      if (pathname.includes("project_id=")) {
        const url = new URL(pathname,"https://fake.example");
        const pid = url.searchParams.get("project_id");
        return {status:"ok",total:1,activities:[{"Project ID":pid,
          Timestamp:"2026-11-29T11:00:00","Update Type":"Client meeting",
          "Outcome / Summary":"Quote requested",Owner:"Asha"}]};
      }
      return {status:"ok",total:1,activities:[{"Project ID":"1",
        Timestamp:"2026-11-29T11:00:00","Update Type":"Client meeting",
        "Outcome / Summary":"Quote requested",Owner:"Asha"}]};
    }
    if (pathname.startsWith("/api/operations?"))
      return {writes_enabled:badOperations,operations:[],count:0};
    if (pathname === "/api/updates/preview")
      return {status:"review_required",writes_enabled:false,proposed_changes:{
        "Next Action":{current:"Call client",proposed:"Send quotation"}
      }};
    if (pathname === "/api/updates/review")
      return {status:"review_required",writes_enabled:false,review_token:"signed-test-token",
        expires_at:Math.floor(Date.now()/1000)+300};
    if (pathname === "/api/updates/validate-approval")
      return {status:"approval_validated",writes_enabled:false};
    throw new Error("Unmocked endpoint " + pathname);
  };
  const document = {
    getElementById(id) {
      if (!elements.has(id)) throw new Error("Dashboard accesses missing element " + id);
      return elements.get(id);
    },
    createElement(tag) {return new Element(tag);},
    body:new Element("body")
  };
  const fetch = async (url, options) => {
    calls.push({url,options});
    const body = mockData(url,options);
    return {status:200,ok:true,headers:{get(){return "application/json";}},
      async json(){return body;}};
  };
  const context = vm.createContext({
    document,fetch,URL,AbortController,Blob,setTimeout,clearTimeout,
    window:{confirm(){return true;}}
  });
  vm.runInContext(helperJS,context,{filename:"dashboard_helpers.js"});
  vm.runInContext(appJS,context,{filename:"dashboard.js"});
  const el = id => elements.get(id);
  return {el,calls,projects,document};
}

test("initial dashboard loads authenticated data and genuine Activity History fields", async () => {
  const {el,calls} = boot();
  el("apiKey").value = "private-test-key";
  await el("load").trigger("click");
  assert.match(el("message").textContent,/All four read-only APIs loaded/);
  assert.equal(el("total").textContent,53);
  assert.equal(el("projects").children.length,50);
  assert.match(el("activities").children[0].textContent,/Quote requested/);
  assert.match(el("activities").children[0].textContent,/Client meeting/);
  assert.ok(calls.every(call => call.options.headers["X-API-Key"] === "private-test-key"));
  assert.ok(calls.every(call => call.options.method === "GET"));
  assert.equal(el("apiKey").value,"");
});

test("bulk loading, filters, sorting and CSV export run against loaded projects", async () => {
  const {el,calls} = boot();
  el("apiKey").value = "private-test-key";
  await el("load").trigger("click");
  assert.equal(el("loadAll").disabled,false);
  await el("loadAll").trigger("click");
  assert.equal(el("projects").children.length,53);
  assert.match(el("projectMeta").textContent,/all loaded/);
  assert.ok(calls.some(c => c.url === "/api/projects?limit=50&offset=50"));
  el("statusFilter").value = "Won"; await el("statusFilter").trigger("change");
  assert.equal(el("projects").children.length,26);
  el("statusFilter").value = ""; await el("statusFilter").trigger("change");
  el("filter").value = "Pithampur"; await el("filter").trigger("input");
  assert.equal(el("projects").children.length,1);
  el("filter").value = ""; await el("filter").trigger("input");
  el("projectSort").value = "due_asc"; await el("projectSort").trigger("change");
  assert.equal(el("projects").children[0].children[0].children[0].textContent,"2");
  await el("exportProjects").trigger("click");
  assert.match(el("message").textContent,/Exported 53 filtered/);
});

test("project drilldown and draft review never send a persistent mutation request", async () => {
  const {el,calls} = boot();
  el("apiKey").value = "private-test-key";
  await el("load").trigger("click");
  const projectButton = el("projects").children[0].children[0].children[0];
  await projectButton.trigger("click");
  assert.equal(el("detailPanel").hidden,false);
  assert.match(el("projectActivities").children[0].textContent,/Quote requested/);
  el("draftTranscript").value = "Client meeting notes";
  await el("draftTranscript").trigger("input");
  el("draftAction").value = "Send quotation";
  await el("draftAction").trigger("input");
  await el("previewDraft").trigger("click");
  assert.equal(el("createReview").disabled,false);
  await el("createReview").trigger("click");
  assert.equal(el("validateReview").disabled,false);
  await el("validateReview").trigger("click");
  assert.match(el("reviewStatus").textContent,/NO RECORD SAVED/);
  const posts = calls.filter(c => c.options.method === "POST");
  assert.deepEqual(posts.map(p=>p.url),[
    "/api/updates/preview","/api/updates/review",
    "/api/updates/validate-approval"
  ]);
  assert.ok(posts.every(p=>!p.url.includes("write") && !p.url.includes("commit")));
  await el("clear").trigger("click");
  assert.equal(el("projects").children.length,0);
  assert.equal(el("detailPanel").hidden,true);
});

test("invalid operation payload cannot produce all-success status", async () => {
  const {el} = boot({badOperations:true});
  el("apiKey").value = "private-test-key";
  await el("load").trigger("click");
  assert.match(el("message").textContent,/Unavailable or invalid: operations/);
  assert.match(el("operationMeta").textContent,/unavailable/);
});
