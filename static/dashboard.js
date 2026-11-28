"use strict";
(() => {
  const $ = id => document.getElementById(id);
  let key = "";
  let projects = [];
  let nextOffset = 0;
  let projectTotal = 0;
  let generation = 0;
  let selectionGeneration = 0;
  let selectedProjectId = "";
  let activityOffset = 0;
  let activityTotal = 0;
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
  function refreshFilterOptions() {
    for (const [field, id] of [["Current Stage", "stageFilter"], ["Owner", "ownerFilter"]]) {
      const select = $(id), previous = select.value;
      const values = [...new Set(projects.map(p => String(p[field] || "").trim()).filter(Boolean))]
        .sort((a, b) => a.localeCompare(b));
      select.replaceChildren();
      const all = document.createElement("option");
      all.value = ""; all.textContent = "All " + (field === "Owner" ? "owners" : "stages");
      select.appendChild(all);
      values.forEach(v => { const opt = document.createElement("option");
        opt.value = v; opt.textContent = v; select.appendChild(opt); });
      select.value = values.includes(previous) ? previous : "";
    }
  }
  function visibleProjects() {
    const q = $("filter").value.trim().toLowerCase();
    return projects.filter(p =>
      (!$("stageFilter").value || p["Current Stage"] === $("stageFilter").value) &&
      (!$("ownerFilter").value || p["Owner"] === $("ownerFilter").value) &&
      ["Project ID", "Client", "Project Name", "Current Stage", "Owner", "Next Action", "Next Due Date"]
        .some(f => String(p[f] ?? "").toLowerCase().includes(q)));
  }
  function renderProjects() {
    const tbody = $("projects"); tbody.replaceChildren();
    const fields = ["Project ID", "Client", "Project Name", "Current Stage", "Owner", "Next Action", "Next Due Date"];
    const visible = visibleProjects();
    visible.forEach(p => {
      const tr = document.createElement("tr");
      fields.forEach((f, i) => {
        const td = document.createElement("td");
        if (i === 0) {
          const button = document.createElement("button");
          button.type = "button"; button.className = "project-select";
          button.textContent = String(p[f] ?? "");
          button.addEventListener("click", () => selectProject(p));
          td.appendChild(button);
        } else { add(td, "span", p[f]); }
        tr.appendChild(td);
      });
      tbody.appendChild(tr);
    });
    $("projectMeta").textContent = projects.length + " of " + projectTotal + " loaded; " + visible.length + " shown";
    $("more").disabled = !key || nextOffset >= projectTotal;
    $("exportProjects").disabled = !key || !visible.length;
  }
  async function loadPage(token, gen) {
    const data = await get("/api/projects?limit=50&offset=" + nextOffset, token);
    if (gen !== generation) return;
    if (!Array.isArray(data.projects) || !Number.isInteger(data.total)) throw new Error("Invalid projects response");
    projects.push(...data.projects);
    nextOffset += data.projects.length;
    projectTotal = data.total;
    if (!data.projects.length) nextOffset = projectTotal;
    refreshFilterOptions();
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
    for (const [id, items] of [["dueToday", d.due_today || []], ["upcomingActions", d.upcoming || []]]) {
      clearList(id);
      items.slice(0, 50).forEach(x => add($(id), "li",
        [x.client, x.project_name, x.next_action, x.next_due_date].filter(Boolean).join(" | ")));
      if (!items.length) add($(id), "li", "No actions reported");
    }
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
  async function selectProject(project) {
    const token = key;
    if (!token) return;
    const gen = generation;
    const selected = ++selectionGeneration;
    const id = String(project["Project ID"] ?? "").trim();
    selectedProjectId = id;
    clearDraft();
    if (!id) { say("Project ID is missing."); return; }
    $("detailPanel").hidden = false;
    const details = $("projectDetail"); details.replaceChildren();
    Object.entries(project).forEach(([name, value]) => {
      const wrap = document.createElement("div");
      add(wrap, "dt", name);
      add(wrap, "dd", value);
      details.appendChild(wrap);
    });
    clearList("projectActivities"); clearList("projectOperations");
    activityOffset = 0; activityTotal = 0;
    $("moreProjectActivities").disabled = true;
    $("detailStatus").textContent = "Loading activity history...";
    $("projectOperationStatus").textContent = "Loading operations...";
    const encoded = encodeURIComponent(id);
    const results = await Promise.allSettled([
      get("/api/activities?limit=50&offset=0&project_id=" + encoded, token),
      get("/api/operations?limit=50&project_id=" + encoded, token)
    ]);
    if (gen !== generation || selected !== selectionGeneration) return;
    if (results[0].status === "fulfilled") {
      const data = results[0].value;
      activityTotal = Number(data.total) || 0;
      activityOffset = (data.activities || []).length;
      $("detailStatus").textContent = activityOffset + " of " + activityTotal + " activities loaded";
      $("moreProjectActivities").disabled = activityOffset >= activityTotal;
      (data.activities || []).forEach(item =>
        add($("projectActivities"), "li", Object.entries(item)
          .filter(([,v]) => v != null && String(v).trim())
          .map(([k,v]) => k + ": " + v).join(" | ")));
    } else $("detailStatus").textContent = "Activity history unavailable.";
    if (results[1].status === "fulfilled") {
      const data = results[1].value;
      const items = data.operations || [];
      $("projectOperationStatus").textContent = String(items.length) + " operations shown";
      items.forEach(item => add($("projectOperations"), "li",
        [item.operation_id, item.state, item.created_at].filter(Boolean).join(" | ")));
    } else $("projectOperationStatus").textContent = "Operations unavailable.";
  }
  $("closeDetail").addEventListener("click", () => {
    selectionGeneration++;
    selectedProjectId = "";
    clearDraft();
    $("detailPanel").hidden = true;
    $("projectDetail").replaceChildren();
    clearList("projectActivities"); clearList("projectOperations");
  });
  function reset() {
    generation++;
    selectionGeneration++;
    selectedProjectId = "";
    clearDraft();
    $("detailPanel").hidden = true;
    $("projectDetail").replaceChildren();
    clearList("projectActivities"); clearList("projectOperations");
    key = ""; $("apiKey").value = ""; projects = []; nextOffset = 0; projectTotal = 0;
    $("stageFilter").replaceChildren(); $("ownerFilter").replaceChildren();
    $("exportProjects").disabled = true; $("moreProjectActivities").disabled = true;
    ["projects", "stages", "due", "dueToday", "upcomingActions", "activities", "operations"].forEach(clearList);
    ["total", "overdue", "today", "upcoming"].forEach(id => $(id).textContent = "—");
    $("projectMeta").textContent = ""; $("operationMeta").textContent = "";
    $("more").disabled = true; say("Session cleared. No credentials retained.");
  }
  $("clear").addEventListener("click", reset);
  $("filter").addEventListener("input", renderProjects);
  $("stageFilter").addEventListener("change", renderProjects);
  $("ownerFilter").addEventListener("change", renderProjects);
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