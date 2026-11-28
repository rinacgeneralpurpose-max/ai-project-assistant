"use strict";
(() => {
  const $ = id => document.getElementById(id);
  const H = globalThis.DashboardHelpers;
  let key = "";
  let projects = [];
  let nextOffset = 0;
  let projectTotal = 0;
  let generation = 0;
  let selectionGeneration = 0;
  let selectedProjectId = "";
  let activityOffset = 0;
  let activityTotal = 0;
  let signedReview = null;
  let draftRevision = 0;
  let operationGeneration = 0;
  let globalOperationGeneration = 0;
  let operationRows = [];
  let projectPageLoading = false;
  let activityPageLoading = false;
  let operationsRefreshGeneration = 0;
  let projectLoadGeneration = 0;
  let loadingAllProjects = false;
  const PROJECT_LOAD_CAP = 1000;
  const say = message => { $("message").textContent = message; };
  const add = (parent, tag, value) => {
    const el = document.createElement(tag);
    el.textContent = String(value ?? "");
    parent.appendChild(el);
    return el;
  };
  const clearList = id => { $(id).replaceChildren(); };
  const REQUEST_TIMEOUT_MS = 15000;
  async function requestJson(path, token, options = {}) {
    const controller = new AbortController();
    const timeout = setTimeout(() => controller.abort(), REQUEST_TIMEOUT_MS);
    try {
      const response = await fetch(path, {
        method: "GET",
        ...(options.method === "POST" ? {method: "POST"} : {}),
        credentials: "same-origin",
        cache: "no-store",
        signal: controller.signal,
        headers: {
          "X-API-Key": token,
          "Accept": "application/json",
          ...(options.method === "POST" ? {"Content-Type": "application/json"} : {})
        },
        ...(options.method === "POST" ? {body: JSON.stringify(options.payload)} : {})
      });
      if (!response.ok && options.method !== "POST")
        throw new Error(response.status === 401 ? "Authentication rejected (401)" :
          response.status === 503 ? "Service not configured (503)" :
          "API request failed (" + response.status + ")");
      const contentType = response.headers.get("content-type") || "";
      if (!contentType.toLowerCase().includes("application/json"))
        throw new Error("Expected JSON response");
      return {code: response.status, body: await response.json()};
    } finally {
      clearTimeout(timeout);
    }
  }
  async function get(path, token) {
    const {body} = await requestJson(path, token, {method: "GET"});
    return body;
  }
  function refreshFilterOptions() {
    for (const [field, id] of [["Current Stage", "stageFilter"], ["Owner", "ownerFilter"], ["Opportunity Status", "statusFilter"]]) {
      const select = $(id), previous = select.value;
      const values = [...new Set(projects.map(p => String(p[field] || "").trim()).filter(Boolean))]
        .sort((a, b) => a.localeCompare(b));
      select.replaceChildren();
      const all = document.createElement("option");
      all.value = ""; all.textContent = field === "Owner" ? "All owners" :
        field === "Opportunity Status" ? "All statuses" : "All stages";
      select.appendChild(all);
      values.forEach(v => { const opt = document.createElement("option");
        opt.value = v; opt.textContent = v; select.appendChild(opt); });
      select.value = values.includes(previous) ? previous : "";
    }
  }
  function visibleProjects() {
    return H.projectRows(projects, {
      search: $("filter").value,
      stage: $("stageFilter").value,
      owner: $("ownerFilter").value,
      status: $("statusFilter").value,
      sort: $("projectSort").value
    });
  }
  function renderProjects() {
    const tbody = $("projects"); tbody.replaceChildren();
    const fields = ["Project ID", "Client", "Project Name", "Current Stage", "Owner", "Next Action", "Next Due Date"];
    const visible = visibleProjects();
    visible.forEach(p => {
      const tr = document.createElement("tr");
      fields.forEach((f, i) => {
        const td = document.createElement("td");
        if (i === 0 && String(p[f] ?? "").trim()) {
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
    $("projectMeta").textContent = projects.length + " distinct of " + projectTotal +
      " projects loaded; " + visible.length + " match filters" +
      (nextOffset >= projectTotal ? " (all loaded)" : " (partial dataset)");
    $("more").disabled = !key || projectPageLoading || loadingAllProjects || nextOffset >= projectTotal;
    $("loadAll").disabled = !key || projectPageLoading || loadingAllProjects ||
      nextOffset >= projectTotal || nextOffset >= PROJECT_LOAD_CAP;
    $("exportProjects").disabled = !key || !visible.length;
  }
  async function loadPage(token, gen) {
    if (projectPageLoading) return;
    projectPageLoading = true;
    const offset = nextOffset, loadId = ++projectLoadGeneration;
    $("more").disabled = true;
    try {
      const data = await get("/api/projects?limit=50&offset=" + offset, token);
      if (gen !== generation || loadId !== projectLoadGeneration) return;
      if (!Array.isArray(data.projects) || !Number.isSafeInteger(data.total) ||
          data.total < offset + data.projects.length || data.projects.length > 50 ||
          data.projects.some(p => !p || typeof p !== "object" || Array.isArray(p)) ||
          (data.projects.length === 0 && offset < data.total)) throw new Error("Invalid projects response");
      // The page request uses a fixed offset; never advance it from a filtered view.
      if (offset !== nextOffset) return;
      const seen = new Set(projects.map(p => String(p["Project ID"] ?? "").trim()).filter(Boolean));
      for (const item of data.projects) {
        const id = String(item["Project ID"] ?? "").trim();
        if (!id || !seen.has(id)) { projects.push(item); if (id) seen.add(id); }
      }
      nextOffset = Math.min(data.total, offset + data.projects.length);
      projectTotal = data.total;
      refreshFilterOptions();
      renderProjects();
    } finally {
      if (gen === generation && loadId === projectLoadGeneration) {
        projectPageLoading = false;
        $("more").disabled = loadingAllProjects || nextOffset >= projectTotal;
      }
    }
  }
  function validDashboard(d) {
    return d && typeof d === "object" &&
      ["total_projects", "overdue_count", "due_today_count", "upcoming_count"]
        .every(k => Number.isSafeInteger(d[k]) && d[k] >= 0) &&
      d.by_stage && typeof d.by_stage === "object" && !Array.isArray(d.by_stage) &&
      ["overdue", "due_today", "upcoming"].every(k => Array.isArray(d[k]));
  }
  function validActivities(d) {
    return d && Array.isArray(d.activities) && d.activities.length <= 20 &&
      Number.isSafeInteger(d.total) && d.total >= d.activities.length;
  }
  function validProjectActivities(d, id, limit, offset) {
    return d && Array.isArray(d.activities) && d.activities.length <= limit &&
      Number.isSafeInteger(d.total) && d.total >= offset + d.activities.length &&
      (d.activities.length > 0 || offset >= d.total) &&
      d.activities.every(x => x && typeof x === "object" && !Array.isArray(x) &&
        String(x["Project ID"] ?? "").trim() === id);
  }
  function validProjectOperations(d, id) {
    return d && d.writes_enabled === false && Array.isArray(d.operations) &&
      d.operations.length <= 50 && d.operations.every(x =>
        x && typeof x === "object" && typeof x.operation_id === "string" &&
        x.operation_id.length > 0 && String(x.project_id) === id);
  }
  function validOperations(d) {
    return d && d.writes_enabled === false && Array.isArray(d.operations) &&
      d.operations.length <= 20 && d.operations.every(x =>
        x && typeof x === "object" && typeof x.operation_id === "string" &&
        x.operation_id.length > 0 && x.project_id != null);
  }
  function renderDashboard(d) {
    $("total").textContent = d.total_projects ?? "—";
    $("overdue").textContent = d.overdue_count ?? "—";
    $("today").textContent = d.due_today_count ?? "—";
    $("upcoming").textContent = d.upcoming_count ?? "—";
    clearList("stages");
    Object.entries(d.by_stage || {}).sort((a,b) => b[1]-a[1]).forEach(([stage,count]) =>
      add($("stages"), "li", stage + ": " + count));
    for (const [id, items, descending, limit] of [
      ["due", d.overdue || [], false, 30],
      ["dueToday", d.due_today || [], false, 50],
      ["upcomingActions", d.upcoming || [], false, 50]
    ]) {
      clearList(id);
      const ordered = H.actionRows(items, descending);
      ordered.slice(0, limit).forEach(item => add($(id), "li", H.actionLabel(item)));
      if (!ordered.length) add($(id), "li", "No actions reported");
      if (ordered.length > limit)
        add($(id), "li", (ordered.length - limit) + " additional actions not shown");
    }
  }
  function renderActivities(d) {
    clearList("activities");
    (d.activities || []).forEach(item => add($("activities"), "li", H.activityLabel(item)));
    if (!(d.activities || []).length) add($("activities"), "li", "No activities reported");
  }
  function operationLabel(x) {
    return [x.operation_id, x.project_id, x.state,
      x.recovery_required ? "RECOVERY REQUIRED" : "",
      x.recovery_reviewed ? "Recovery reviewed" : ""].filter(Boolean).join(" | ");
  }
  function appendOperation(parent, operation) {
    const li = document.createElement("li");
    const button = document.createElement("button");
    button.type = "button";
    button.className = "operation-open";
    button.textContent = operationLabel(operation);
    button.addEventListener("click", () => openOperation(operation, parent.id === "operations"));
    li.appendChild(button);
    parent.appendChild(li);
  }
  function renderOperations(d) {
    operationRows = d.operations;
    $("operationMeta").textContent = operationRows.length + " recent operations (maximum 20)";
    renderOperationFilter();
    $("refreshOperations").disabled = !key;
  }
  function renderOperationFilter() {
    clearList("operations");
    const filter = $("operationFilter").value;
    const filtered = operationRows.filter(x =>
      !filter || filter === "recovery" && x.recovery_required ||
      filter === "reviewed" && x.recovery_reviewed);
    filtered.forEach(x => appendOperation($("operations"), x));
    $("operationFilterMeta").textContent = filtered.length + " of " + operationRows.length + " loaded operations shown";
    if (!filtered.length) add($("operations"), "li", "No matching operations in the latest 20");
  }
  function addDetail(dl, label, value) {
    const wrapper = document.createElement("div");
    add(wrapper, "dt", label);
    add(wrapper, "dd", value);
    dl.appendChild(wrapper);
  }
  function closeOperation() {
    operationGeneration++;
    $("operationDetailPanel").hidden = true;
    $("operationSummary").replaceChildren();
    $("operationRecovery").replaceChildren();
    clearList("operationEvents");
    $("operationDetailStatus").textContent = "";
  }
  $("closeOperationDetail").addEventListener("click", closeOperation);
  function closeGlobalOperation() {
    globalOperationGeneration++;
    $("globalOperationPanel").hidden = true;
    $("globalOperationSummary").replaceChildren();
    $("globalOperationRecovery").replaceChildren();
    clearList("globalOperationEvents");
    $("globalOperationStatus").textContent = "";
  }
  $("closeGlobalOperation").addEventListener("click", closeGlobalOperation);
  async function openOperation(operation, global = false) {
    if (!key) return;
    // Global operations must be inspectable even when the corresponding project
    // is not present in the paginated Project Master results.
    if (!global && selectedProjectId !== String(operation.project_id)) return;
    const gen = generation, sel = selectionGeneration;
    const opGen = global ? ++globalOperationGeneration : ++operationGeneration;
    const token = key;
    const prefix = global ? "globalOperation" : "operation";
    const panel = $(global ? "globalOperationPanel" : "operationDetailPanel");
    const summary = $(prefix + "Summary");
    const recovery = $(prefix + "Recovery");
    const eventsList = $(prefix + "Events");
    const status = $(prefix + (global ? "Status" : "DetailStatus"));
    panel.hidden = false;
    summary.replaceChildren(); recovery.replaceChildren(); eventsList.replaceChildren();
    status.textContent = "Loading authenticated audit trail...";
    const current = () => gen === generation &&
      (global ? opGen === globalOperationGeneration :
        sel === selectionGeneration && opGen === operationGeneration);
    try {
      const data = await get("/api/operations/" + encodeURIComponent(operation.operation_id), token);
      if (!current()) return;
      if (data.writes_enabled !== false || data.operation_id !== operation.operation_id ||
          String(data.project_id) !== String(operation.project_id) ||
          !Array.isArray(data.audit_events) || data.audit_events.length > 100 ||
          data.audit_events.some(e => !e || typeof e !== "object" || Array.isArray(e)) ||
          (data.recovery_review != null && (typeof data.recovery_review !== "object" ||
            Array.isArray(data.recovery_review)))) {
        throw new Error("Operation identity mismatch");
      }
      for (const [label, value] of [
        ["Operation ID", data.operation_id], ["Project ID", data.project_id],
        ["State", data.state], ["Recovery required", data.recovery_required ? "Yes" : "No"]
      ]) addDetail(summary, label, value);
      const events = data.audit_events;
      events.forEach(event => add(eventsList, "li",
        [event.occurred_at, event.event_type].filter(Boolean).join(" | ")));
      if (!events.length) add(eventsList, "li", "No audit events returned");
      if (data.recovery_review) {
        addDetail(recovery, "Decision", data.recovery_review.decision);
        addDetail(recovery, "Recorded at", data.recovery_review.created_at);
      } else addDetail(recovery, "Review", "No recovery review recorded");
      status.textContent = "Audit loaded; showing up to 100 events. Read-only.";
    } catch (_) {
      if (current()) {
        summary.replaceChildren(); recovery.replaceChildren(); eventsList.replaceChildren();
        status.textContent = "Audit unavailable or inconsistent. No data changed.";
      }
    }
  }
  $("operationFilter").addEventListener("change", renderOperationFilter);
  $("refreshOperations").addEventListener("click", async () => {
    if (!key) return;
    const gen = generation, token = key, refresh = ++operationsRefreshGeneration;
    $("refreshOperations").disabled = true;
    try {
      const data = await get("/api/operations?limit=20", token);
      if (!validOperations(data))
        throw new Error("Invalid operation listing");
      if (gen === generation && refresh === operationsRefreshGeneration) renderOperations(data);
    } catch (_) {
      if (gen === generation && refresh === operationsRefreshGeneration) {
        $("operationMeta").textContent = "Operation refresh failed.";
        $("refreshOperations").disabled = false;
      }
    }
  });
  async function selectProject(project) {
    const token = key;
    if (!token) return;
    const gen = generation;
    const selected = ++selectionGeneration;
    const id = String(project["Project ID"] ?? "").trim();
    selectedProjectId = id;
    closeOperation();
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
    activityOffset = 0; activityTotal = 0; activityPageLoading = false;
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
      if (!validProjectActivities(data, id, 50, 0)) {
        $("detailStatus").textContent = "Invalid activity response. No history displayed.";
      } else {
      activityTotal = data.total;
      activityOffset = data.activities.length;
      $("detailStatus").textContent = activityOffset + " of " + activityTotal + " activities loaded";
      $("moreProjectActivities").disabled = activityOffset >= activityTotal;
      data.activities.forEach(item =>
        add($("projectActivities"), "li", H.activityLabel(item)));
      }
    } else $("detailStatus").textContent = "Activity history unavailable.";
    if (results[1].status === "fulfilled") {
      const data = results[1].value;
      const items = data.operations;
      if (!validProjectOperations(data, id)) {
        $("projectOperationStatus").textContent = "Invalid operation response. No operations displayed.";
      } else {
        $("projectOperationStatus").textContent = String(items.length) + " operations shown";
        items.forEach(item => appendOperation($("projectOperations"), item));
      }
    } else $("projectOperationStatus").textContent = "Operations unavailable.";
  }
  $("closeDetail").addEventListener("click", () => {
    selectionGeneration++;
    selectedProjectId = "";
    closeOperation();
    clearDraft();
    $("detailPanel").hidden = true;
    $("projectDetail").replaceChildren();
    clearList("projectActivities"); clearList("projectOperations");
    activityOffset = 0; activityTotal = 0; activityPageLoading = false;
    $("moreProjectActivities").disabled = true;
  });
  function discardReview(message = "Signed review discarded. No changes saved.") {
    signedReview = null;
    $("createReview").disabled = true;
    $("validateReview").disabled = true;
    $("discardReview").disabled = true;
    $("reviewStatus").textContent = message;
  }
  function currentDraft() {
    const changes = {};
    for (const [id, field] of [
      ["draftStage", "Current Stage"], ["draftStatus", "Opportunity Status"],
      ["draftLatest", "Latest Update"], ["draftAction", "Next Action"]]) {
      if ($(id).value.trim()) changes[field] = $(id).value.trim();
    }
    if ($("draftDue").value) {
      const [year, month, day] = $("draftDue").value.split("-");
      changes["Next Due Date"] = day + "/" + month + "/" + year;
    }
    return {project_id: selectedProjectId, transcript: $("draftTranscript").value.trim(), changes};
  }
  async function reviewRequest(path, payload, token) {
    return requestJson(path, token, {method: "POST", payload});
  }
  for (const id of ["draftTranscript", "draftStage", "draftStatus", "draftLatest", "draftAction", "draftDue"]) {
    $(id).addEventListener("input", () => {
      draftRevision++;
      discardReview("Draft edited; previous signed review invalidated.");
      $("draftPreview").replaceChildren();
      $("draftStatusMessage").textContent = "Draft changed. Validate again before preparing a signed review.";
    });
  }
  $("discardReview").addEventListener("click", () => discardReview());
  $("createReview").addEventListener("click", async () => {
    if (!key || !selectedProjectId || $("createReview").disabled) return;
    const gen = generation, sel = selectionGeneration, rev = draftRevision, token = key;
    $("createReview").disabled = true;
    $("reviewStatus").textContent = "Preparing short-lived signed review...";
    try {
      const {code, body} = await reviewRequest("/api/updates/review", currentDraft(), token);
      if (gen !== generation || sel !== selectionGeneration || rev !== draftRevision) return;
      if (code !== 200 || body.status !== "review_required" || body.writes_enabled !== false ||
          !body.review_token || !Number.isInteger(body.expires_at)) {
        discardReview("Review could not be prepared. Check signing configuration and draft.");
        return;
      }
      signedReview = {token: body.review_token, expiresAt: body.expires_at};
      $("validateReview").disabled = false;
      $("discardReview").disabled = false;
      $("reviewStatus").textContent = "Signed review prepared, expires " +
        new Date(body.expires_at * 1000).toLocaleString() + ". Validation only; no write will occur.";
    } catch (_) {
      if (gen === generation && sel === selectionGeneration && rev === draftRevision)
        discardReview("Review endpoint unavailable. No changes saved.");
    }
  });
  $("validateReview").addEventListener("click", async () => {
    if (!signedReview || !key || !selectedProjectId) return;
    if (Math.floor(Date.now() / 1000) >= signedReview.expiresAt) {
      discardReview("Review expired. Prepare a new review.");
      return;
    }
    if (!window.confirm("Validate this signed review? This checks the approval and current values only. No data will be saved.")) return;
    const gen = generation, sel = selectionGeneration, rev = draftRevision, token = key;
    const reviewToken = signedReview.token;
    $("validateReview").disabled = true;
    $("reviewStatus").textContent = "Checking signature, expiry and project conflicts...";
    try {
      const {code, body} = await reviewRequest("/api/updates/validate-approval",
        {approve: true, review_token: reviewToken}, token);
      if (gen !== generation || sel !== selectionGeneration || rev !== draftRevision) return;
      discardReview(code === 200 && body.status === "approval_validated" && body.writes_enabled === false
        ? "Approval validated against current project values. NO RECORD SAVED; writes remain disabled."
        : "Validation failed (" + code + "). Draft was not saved; prepare a new review.");
    } catch (_) {
      if (gen === generation && sel === selectionGeneration && rev === draftRevision)
        discardReview("Approval validation unavailable. No changes saved.");
    }
  });
  function clearDraft() {
    draftRevision++;
    discardReview("No signed review prepared. No changes saved.");
    for (const id of ["draftTranscript", "draftStage", "draftStatus", "draftLatest", "draftAction", "draftDue"])
      $(id).value = "";
    $("draftStatusMessage").textContent = "";
    $("draftPreview").replaceChildren();
  }
  $("clearDraft").addEventListener("click", clearDraft);
  $("previewDraft").addEventListener("click", async () => {
    if (!key || !selectedProjectId) return;
    const token = key, gen = generation, selected = selectionGeneration;
    const changes = {};
    for (const [id, field] of [
      ["draftStage", "Current Stage"], ["draftStatus", "Opportunity Status"],
      ["draftLatest", "Latest Update"], ["draftAction", "Next Action"]]) {
      if ($(id).value.trim()) changes[field] = $(id).value.trim();
    }
    if ($("draftDue").value) {
      const [year, month, day] = $("draftDue").value.split("-");
      changes["Next Due Date"] = day + "/" + month + "/" + year;
    }
    const transcript = $("draftTranscript").value.trim();
    $("draftPreview").replaceChildren();
    discardReview("Validating draft; signed review not yet prepared.");
    const rev = draftRevision;
    if (!transcript || !Object.keys(changes).length) {
      $("draftStatusMessage").textContent = "Activity notes and at least one proposed change are required.";
      return;
    }
    $("draftStatusMessage").textContent = "Validating draft; no data will be saved...";
    try {
      const {code, body: result} = await reviewRequest("/api/updates/preview",
        {project_id: selectedProjectId, transcript, changes}, token);
      if (gen !== generation || selected !== selectionGeneration || rev !== draftRevision) return;
      if (code !== 200 || result.status !== "review_required" || result.writes_enabled !== false) {
        $("draftStatusMessage").textContent = "Preview rejected (" + code + "). No changes saved.";
        return;
      }
      $("draftStatusMessage").textContent = "Preview validated. Not submitted, approved, or saved.";
      $("createReview").disabled = false;
      const dl = document.createElement("dl");
      Object.entries(result.proposed_changes || {}).forEach(([name, values]) => {
        const wrapper = document.createElement("div");
        add(wrapper, "dt", name);
        add(wrapper, "dd", "Current: " + String(values.current ?? ""));
        add(wrapper, "dd", "Proposed: " + String(values.proposed ?? ""));
        dl.appendChild(wrapper);
      });
      $("draftPreview").appendChild(dl);
    } catch (_) {
      if (gen === generation && selected === selectionGeneration && rev === draftRevision)
        $("draftStatusMessage").textContent = "Preview service unavailable. No changes saved.";
    }
  });
  $("moreProjectActivities").addEventListener("click", async () => {
    if (!key || !selectedProjectId || activityOffset >= activityTotal || activityPageLoading) return;
    const gen = generation, selected = selectionGeneration, offset = activityOffset;
    activityPageLoading = true;
    $("moreProjectActivities").disabled = true;
    try {
      const data = await get("/api/activities?limit=50&offset=" + offset +
        "&project_id=" + encodeURIComponent(selectedProjectId), key);
      if (gen !== generation || selected !== selectionGeneration) return;
      if (offset !== activityOffset || !validProjectActivities(data, selectedProjectId, 50, offset))
        throw new Error("Invalid activity page");
      const rows = data.activities;
      rows.forEach(item => add($("projectActivities"), "li", H.activityLabel(item)));
      activityOffset = offset + rows.length;
      activityTotal = data.total;
      $("detailStatus").textContent = activityOffset + " of " + activityTotal + " activities loaded";
      $("moreProjectActivities").disabled = activityOffset >= activityTotal;
    } catch (_) {
      if (gen === generation && selected === selectionGeneration)
        $("detailStatus").textContent = "Could not load more activities. Retry using Load more activities.";
    } finally {
      if (gen === generation && selected === selectionGeneration) {
        activityPageLoading = false;
        $("moreProjectActivities").disabled = activityOffset >= activityTotal;
      }
    }
  });
  $("exportProjects").addEventListener("click", () => {
    if (!key) return;
    // csvProjects guards against spreadsheet formula execution.
    const rows = visibleProjects();
    const csv = H.csvProjects(rows);
    const url = URL.createObjectURL(new Blob([csv], {type:"text/csv;charset=utf-8"}));
    const link = document.createElement("a");
    link.href = url; link.download = "project-dashboard-loaded.csv";
    document.body.appendChild(link); link.click(); link.remove();
    URL.revokeObjectURL(url);
    say("Exported " + rows.length + " filtered, loaded projects. " +
      (nextOffset >= projectTotal ? "All current project pages were loaded." :
       "This is not a full-database export."));
  });
  function reset() {
    generation++;
    selectionGeneration++;
    selectedProjectId = "";
    closeOperation();
    closeGlobalOperation();
    clearDraft();
    $("detailPanel").hidden = true;
    $("projectDetail").replaceChildren();
    clearList("projectActivities"); clearList("projectOperations");
    key = ""; $("apiKey").value = ""; projects = []; nextOffset = 0; projectTotal = 0;
    $("stageFilter").replaceChildren(); $("ownerFilter").replaceChildren();
    $("statusFilter").replaceChildren(); $("projectSort").value = "client_asc";
    $("filter").value = "";
    $("exportProjects").disabled = true; $("moreProjectActivities").disabled = true;
    operationRows = []; $("refreshOperations").disabled = true;
    activityOffset = 0; activityTotal = 0;
    operationsRefreshGeneration++;
    projectLoadGeneration++;
    projectPageLoading = false; activityPageLoading = false;
    loadingAllProjects = false; $("loadAll").disabled = true;
    $("operationFilter").value = ""; $("operationFilterMeta").textContent = "";
    $("detailStatus").textContent = ""; $("projectOperationStatus").textContent = "";
    ["projects", "stages", "due", "dueToday", "upcomingActions", "activities", "operations"].forEach(clearList);
    ["total", "overdue", "today", "upcoming"].forEach(id => $(id).textContent = "—");
    $("projectMeta").textContent = ""; $("operationMeta").textContent = "";
    $("more").disabled = true; say("Session cleared. No credentials retained.");
  }
  $("clear").addEventListener("click", reset);
  $("filter").addEventListener("input", renderProjects);
  $("stageFilter").addEventListener("change", renderProjects);
  $("ownerFilter").addEventListener("change", renderProjects);
  $("statusFilter").addEventListener("change", renderProjects);
  $("projectSort").addEventListener("change", renderProjects);
  $("more").addEventListener("click", async () => {
    const gen = generation, token = key;
    $("more").disabled = true;
    try { await loadPage(token, gen); }
    catch (_) { if (gen === generation) {
      say("Could not load more projects. Retry using Load more.");
      $("more").disabled = nextOffset >= projectTotal;
    }}
  });
  $("loadAll").addEventListener("click", async () => {
    if (!key || loadingAllProjects || projectPageLoading ||
        nextOffset >= projectTotal || nextOffset >= PROJECT_LOAD_CAP) return;
    const token = key, gen = generation;
    loadingAllProjects = true;
    renderProjects();
    try {
      while (gen === generation && nextOffset < projectTotal &&
             nextOffset < PROJECT_LOAD_CAP) {
        const previous = nextOffset;
        await loadPage(token, gen);
        if (gen !== generation) return;
        if (nextOffset <= previous) throw new Error("Project paging made no progress");
        say("Loading project records: " + nextOffset + " of " + projectTotal);
      }
      if (gen === generation) say(nextOffset >= projectTotal ?
        "All project pages loaded. Filters and CSV export now cover the full list." :
        "Loaded first " + nextOffset + " projects; automatic loading capped at " +
        PROJECT_LOAD_CAP + ". Remaining pages are not included.");
    } catch (_) {
      if (gen === generation)
        say("Bulk loading stopped. Already loaded records remain available. Retry Load all.");
    } finally {
      if (gen === generation) {
        loadingAllProjects = false;
        renderProjects();
      }
    }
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
    const valid = [
      results[0].status === "fulfilled",
      results[1].status === "fulfilled" && validDashboard(results[1].value),
      results[2].status === "fulfilled" && validActivities(results[2].value),
      results[3].status === "fulfilled" && validOperations(results[3].value)
    ];
    if (valid[1]) renderDashboard(results[1].value);
    if (valid[2]) renderActivities(results[2].value);
    else add($("activities"), "li", "Recent activities unavailable.");
    if (valid[3]) renderOperations(results[3].value);
    else {
      $("operationMeta").textContent = "Operations unavailable; refresh to retry.";
      $("refreshOperations").disabled = false;
    }
    const failures = ["projects", "dashboard", "activities", "operations"]
      .filter((_, i) => !valid[i]);
    say(failures.length ? "Unavailable or invalid: " + failures.join(", ") +
      ". Other sections may be current; retry Load dashboard after checking access."
      : "All four read-only APIs loaded.");

  });
})();