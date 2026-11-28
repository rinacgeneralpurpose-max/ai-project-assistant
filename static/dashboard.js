"use strict";
(() => {
  const $ = id => document.getElementById(id);
  let key = "";
  let projects = [];
  let nextOffset = 0;
  let projectTotal = 0;
  let generation = 0;
  const say = message => { $("message").textContent = message; };
  const add = (parent, tag, value) => {
    const el = document.createElement(tag);
    el.textContent = String(value ?? "");
    parent.appendChild(el);
    return el;
  };
  const clearList = id => { $(id).replaceChildren(); };
  async function get(path, token) {
    const response = await fetch(path, {
      method: "GET", credentials: "same-origin", cache: "no-store",
      headers: {"X-API-Key": token, "Accept": "application/json"}
    });
    if (!response.ok) throw new Error(response.status === 401 ? "Authentication rejected (401)" :
      response.status === 503 ? "Service not configured (503)" : "API request failed (" + response.status + ")");
    return response.json();
  }
  function renderProjects() {
    const q = $("filter").value.trim().toLowerCase();
    const tbody = $("projects"); tbody.replaceChildren();
    const fields = ["Project ID", "Client", "Project Name", "Current Stage", "Owner", "Next Action", "Next Due Date"];
    const visible = projects.filter(p => fields.some(f => String(p[f] ?? "").toLowerCase().includes(q)));
    visible.forEach(p => {
      const tr = document.createElement("tr");
      fields.forEach(f => add(tr, "td", p[f]));
      tbody.appendChild(tr);
    });
    $("projectMeta").textContent = projects.length + " of " + projectTotal + " loaded; " + visible.length + " shown";
    $("more").disabled = !key || nextOffset >= projectTotal;
  }
  async function loadPage(token, gen) {
    const data = await get("/api/projects?limit=50&offset=" + nextOffset, token);
    if (gen !== generation) return;
    if (!Array.isArray(data.projects) || !Number.isInteger(data.total)) throw new Error("Invalid projects response");
    projects.push(...data.projects);
    nextOffset += data.projects.length;
    projectTotal = data.total;
    if (!data.projects.length) nextOffset = projectTotal;
    renderProjects();
  }
  function renderDashboard(d) {
    $("total").textContent = d.total_projects ?? "—";
    $("overdue").textContent = d.overdue_count ?? "—";
    $("today").textContent = d.due_today_count ?? "—";
    $("upcoming").textContent = d.upcoming_count ?? "—";
    clearList("stages");
    Object.entries(d.by_stage || {}).sort((a,b) => b[1]-a[1]).forEach(([stage,count]) =>
      add($("stages"), "li", stage + ": " + count));
    clearList("due");
    (d.overdue || []).slice(0,30).forEach(x =>
      add($("due"), "li", [x.client, x.project_name, x.next_action, x.next_due_date].filter(Boolean).join(" | ")));
    if (!(d.overdue || []).length) add($("due"), "li", "No overdue actions reported");
  }
  function renderActivities(d) {
    clearList("activities");
    (d.activities || []).forEach(x => {
      const values = ["Date", "Project ID", "Activity", "Description", "Remarks"];
      const detail = values.map(k => x[k]).filter(Boolean).join(" | ");
      add($("activities"), "li", detail || Object.values(x).filter(Boolean).slice(0,4).join(" | "));
    });
    if (!(d.activities || []).length) add($("activities"), "li", "No activities reported");
  }
  function renderOperations(d) {
    clearList("operations");
    $("operationMeta").textContent = (d.count ?? 0) + " recent operations";
    (d.operations || []).forEach(x =>
      add($("operations"), "li", [x.operation_id, x.project_id, x.state].filter(Boolean).join(" | ")));
    if (!(d.operations || []).length) add($("operations"), "li", "No operations recorded");
  }
  function reset() {
    generation++;
    key = ""; $("apiKey").value = ""; projects = []; nextOffset = 0; projectTotal = 0;
    ["projects", "stages", "due", "activities", "operations"].forEach(clearList);
    ["total", "overdue", "today", "upcoming"].forEach(id => $(id).textContent = "—");
    $("projectMeta").textContent = ""; $("operationMeta").textContent = "";
    $("more").disabled = true; say("Session cleared. No credentials retained.");
  }
  $("clear").addEventListener("click", reset);
  $("filter").addEventListener("input", renderProjects);
  $("more").addEventListener("click", async () => {
    const gen = generation, token = key;
    $("more").disabled = true;
    try { await loadPage(token, gen); }
    catch (_) { if (gen === generation) say("Could not load more projects."); }
  });
  $("load").addEventListener("click", async () => {
    const token = $("apiKey").value.trim();
    reset();
    if (!token) { say("API key required."); return; }
    key = token;
    const gen = generation;
    say("Loading read-only data...");
    const results = await Promise.allSettled([
      loadPage(token, gen),
      get("/api/dashboard", token),
      get("/api/activities?limit=20", token),
      get("/api/operations?limit=20", token)
    ]);
    if (gen !== generation) return;
    if (results[1].status === "fulfilled") renderDashboard(results[1].value);
    if (results[2].status === "fulfilled") renderActivities(results[2].value);
    if (results[3].status === "fulfilled") renderOperations(results[3].value);
    const failures = ["projects", "dashboard", "activities", "operations"]
      .filter((_, i) => results[i].status === "rejected");
    say(failures.length ? "Unavailable: " + failures.join(", ") + ". Verify access and service configuration."
      : "All four read-only APIs loaded.");
  });
})();