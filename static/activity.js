"use strict";
(() => {
  const $ = id => document.getElementById(id);
  let idToken = "";
  let subject = "";
  let roles = new Set();
  let selected = null;
  let sheetsEnabled = false;
  let requestKey = null;
  let requestInFlight = false;
  let generation = 0;
  const text = (id, value) => { $(id).textContent = String(value ?? ""); };
  const add = (node, tag, value) => {
    const el = document.createElement(tag);
    el.textContent = String(value ?? "");
    node.appendChild(el);
    return el;
  };
  const role = name => roles.has(name);
  const hasIdentity = () => Boolean(idToken);
  function updateControls() {
    $("submit").disabled = !hasIdentity() || !role("requester") || requestInFlight;
    $("refresh").disabled = !hasIdentity();
    $("signout").disabled = !hasIdentity();
    const r = selected;
    const self = r && r.requester_sub === subject;
    const state = r && r.status;
    $("approve").disabled = !r || !role("reviewer") || self || state !== "pending_review";
    $("reject").disabled = $("approve").disabled;
    $("apply").disabled = !r || !sheetsEnabled || !role("applier") ||
      self || state !== "approved";
    $("recover").disabled = !r || !sheetsEnabled || !role("recovery") ||
      self || r.applier_sub === subject ||
      !["applying", "reconciliation_required"].includes(state);
  }
  function clearSession() {
    generation++;
    idToken = ""; subject = ""; roles = new Set(); selected = null;
    requestKey = null; requestInFlight = false;
    $("selectedPanel").hidden = true;
    $("queue").replaceChildren();
    $("details").replaceChildren(); $("changes").replaceChildren();
    $("events").replaceChildren();
    $("reviewNote").value = "";
    text("who", "Not signed in");
    text("submitStatus", "");
    updateControls();
    if (window.google?.accounts?.id) window.google.accounts.id.disableAutoSelect();
  }
  $("signout").addEventListener("click", clearSession);
  async function api(path, method="GET", payload=null, token=idToken) {
    const controller = new AbortController();
    const timeout = setTimeout(() => controller.abort(), method === "GET" ? 15000 : 35000);
    try {
      const response = await fetch(path, {
        method, signal:controller.signal, credentials:"same-origin", cache:"no-store",
        headers: {
          "Accept": "application/json",
          ...(token ? {"Authorization": "Bearer " + token} : {}),
          ...(method === "POST" ? {"Content-Type":"application/json"} : {})
        },
        ...(method === "POST" ? {body: JSON.stringify(payload || {})} : {})
      });
      if (!(response.headers.get("content-type") || "").includes("application/json"))
        throw new Error("Service returned an unexpected response");
      const body = await response.json();
      if (!response.ok) {
        if (response.status === 403) throw new Error("Account not authorized or token expired");
        if (response.status === 503) throw new Error("Activity workflow not configured");
        if (response.status === 409) throw new Error("Activity conflict, already processed or recovery lock");
        throw new Error("Request rejected (" + response.status + ")");
      }
      return body;
    } finally { clearTimeout(timeout); }
  }
  async function refresh() {
    if (!hasIdentity()) return;
    const gen = generation;
    $("refresh").disabled = true;
    text("detailStatus", "Reading activity requests...");
    try {
      const filter = $("stateFilter").value;
      const result = await api("/api/activity/requests?limit=100" +
        (filter ? "&status=" + encodeURIComponent(filter) : ""));
      if (gen !== generation) return;
      $("queue").replaceChildren();
      (result.records || []).forEach(item => {
        const li = document.createElement("li");
        const button = document.createElement("button");
        button.type = "button";
        button.textContent = [item.project_id, item.status,
          item.created_at, item.submission_id].filter(Boolean).join(" | ");
        button.addEventListener("click", () => openActivity(item.submission_id));
        li.appendChild(button); $("queue").appendChild(li);
      });
      if (!result.records?.length) add($("queue"), "li", "No accessible activity requests");
      text("detailStatus", result.records.length + " requests loaded (maximum 100).");
    } catch (e) {
      if (gen === generation) text("detailStatus", e.message);
    } finally {
      if (gen === generation) updateControls();
    }
  }
  $("refresh").addEventListener("click", refresh);
  $("stateFilter").addEventListener("change", refresh);
  function addField(dl, name, value) {
    const wrap = document.createElement("div");
    add(wrap, "dt", name); add(wrap, "dd", value);
    dl.appendChild(wrap);
  }
  async function openActivity(id) {
    if (!hasIdentity()) return;
    const gen = generation;
    text("detailStatus", "Reading selected activity...");
    try {
      const data = await api("/api/activity/requests/" + encodeURIComponent(id));
      if (gen !== generation) return;
      if (!data.record || data.record.submission_id !== id) throw new Error("Invalid response");
      selected = data.record;
      $("selectedPanel").hidden = false;
      $("details").replaceChildren(); $("changes").replaceChildren();
      $("events").replaceChildren();
      for (const [name, value] of [
        ["Request ID", selected.submission_id], ["Project ID", selected.project_id],
        ["Status", selected.status], ["Requested by", selected.requester_sub],
        ["Reviewed by", selected.reviewer_sub], ["Notes / transcript", selected.transcript],
        ["Created", selected.created_at], ["Reviewer note", selected.reviewer_note],
        ["Applied by", selected.applier_sub]
      ]) addField($("details"), name, value);
      Object.entries(selected.changes || {}).forEach(([field, value]) =>
        addField($("changes"), field,
          "Before: " + String((selected.expected_values || {})[field] ?? "") +
          " | Proposed: " + value));
      (data.events || []).forEach(ev =>
        add($("events"), "li", [ev.occurred_at, ev.action, ev.actor_sub]
          .filter(Boolean).join(" | ")));
      text("detailStatus", "Request loaded. All decisions are separately audited.");
      updateControls();
    } catch (e) {
      if (gen === generation) text("detailStatus", e.message);
    }
  }
  $("close").addEventListener("click", () => {
    selected = null; $("selectedPanel").hidden = true; updateControls();
  });
  const fieldNames = [
    ["stage", "Current Stage"], ["opportunity", "Opportunity Status"],
    ["latestUpdate", "Latest Update"], ["nextAction", "Next Action"]
  ];
  function payload() {
    const changes = {};
    fieldNames.forEach(([id, name]) => {
      if ($(id).value.trim()) changes[name] = $(id).value.trim();
    });
    if ($("due").value) {
      const [year,month,day] = $("due").value.split("-");
      changes["Next Due Date"] = day + "/" + month + "/" + year;
    }
    return {project_id: $("projectId").value.trim(),
      transcript: $("activityText").value.trim(), changes,
      idempotency_key: requestKey || (requestKey = crypto.randomUUID())};
  }
  for (const id of ["projectId","activityText","stage","opportunity",
                    "latestUpdate","nextAction","due"]) {
    $(id).addEventListener("input", () => {
      requestKey = null;
      text("submitStatus", "Draft edited; next submission will get a new request ID.");
    });
  }
  $("submit").addEventListener("click", async () => {
    if (!role("requester") || requestInFlight) return;
    const data = payload();
    if (!data.project_id || !data.transcript || !Object.keys(data.changes).length) {
      text("submitStatus", "Project ID, notes and at least one proposed change are required.");
      return;
    }
    const gen = generation;
    requestInFlight = true; updateControls();
    text("submitStatus", "Recording request in PostgreSQL; Google Sheets unchanged...");
    try {
      const result = await api("/api/activity/requests", "POST", data);
      if (gen !== generation) return;
      text("submitStatus", "Request " + result.submission_id + " — " + result.status +
        (result.replayed ? " (deduplicated)" : "") + ". Await independent review.");
      await refresh();
    } catch (e) {
      if (gen === generation) text("submitStatus", e.message +
        ". Re-submit unchanged fields to safely retry with the same request ID.");
    } finally {
      if (gen === generation) {requestInFlight = false; updateControls();}
    }
  });
  async function decision(path, body, confirmation) {
    if (!selected || !hasIdentity() || !window.confirm(confirmation)) return;
    const gen = generation, id = selected.submission_id;
    text("detailStatus", "Processing verified, audited action...");
    try {
      const result = await api("/api/activity/requests/" + encodeURIComponent(id) +
        path, "POST", body);
      if (gen !== generation) return;
      text("detailStatus", result.status + ". Refreshing immutable audit...");
      await openActivity(id);
      await refresh();
    } catch (e) {
      if (gen === generation) text("detailStatus", e.message);
    }
  }
  $("approve").addEventListener("click", () =>
    decision("/review", {decision:"approve",note:$("reviewNote").value.trim()},
      "Approve this activity? The requester cannot self-approve. This does not write to Sheets."));
  $("reject").addEventListener("click", () =>
    decision("/review", {decision:"reject",note:$("reviewNote").value.trim()},
      "Reject this activity permanently?"));
  $("apply").addEventListener("click", () =>
    decision("/apply", {},
      "Apply the independently approved update and append one Activity History row in ONE Google Sheets batch? Unknown outcomes require independent recovery and will not be retried automatically."));
  $("recover").addEventListener("click", () =>
    decision("/reconcile", {decision:"confirm_applied",evidence:$("reviewNote").value.trim()},
      "Release recovery hold ONLY if Google Sheets positively confirms the update and activity record?"));
  $("dictate").addEventListener("click", () => {
    const Recognition = window.SpeechRecognition || window.webkitSpeechRecognition;
    if (!Recognition) {
      text("submitStatus", "Browser speech recognition is unavailable. Type the notes instead.");
      return;
    }
    if (!window.confirm("Browser speech recognition may send audio to the browser provider. Begin dictation?"))
      return;
    const recognition = new Recognition();
    recognition.lang = $("voiceLanguage").value;
    recognition.interimResults = false;
    recognition.continuous = false;
    recognition.onresult = event => {
      const heard = Array.from(event.results)
        .map(r => r[0]?.transcript || "").join(" ").trim();
      if (heard) {
        $("activityText").value = ($("activityText").value + " " + heard)
          .trim().slice(0,4000);
        $("activityText").dispatchEvent(new Event("input"));
      }
    };
    recognition.onerror = () => text("submitStatus", "Dictation failed; use typed notes.");
    recognition.start();
  });
  async function init() {
    try {
      const config = await api("/api/activity/config", "GET", null, "");
      sheetsEnabled = config.sheets_writes_enabled === true;
      text("mode", config.enabled ?
        (sheetsEnabled ? "Controlled Sheets writing ENABLED — reviewed requests only" :
          "Activity queue available; Google Sheets writing DISABLED") :
        "Activity workflow is disabled until server configuration is completed.");
      if (!config.enabled || !config.google_client_id) return;
      const configureGoogle = () => {
        if (!window.google?.accounts?.id) {
          text("mode", "Google Sign-In library unavailable.");
          return;
        }
        window.google.accounts.id.initialize({
          client_id: config.google_client_id,
          callback: async response => {
            clearSession();
            const gen = generation;
            idToken = response.credential || "";
            if (!idToken) return;
            try {
              const me = await api("/api/activity/me");
              if (gen !== generation) return;
              subject = me.subject;
              roles = new Set(me.roles || []);
              text("who", "Verified account: " + subject + " | Roles: " +
                [...roles].join(", "));
              updateControls();
              await refresh();
            } catch (_) {
              if (gen === generation) {
                clearSession();
                text("who", "Account not allowlisted or sign-in expired.");
              }
            }
          }
        });
        window.google.accounts.id.renderButton($("googleButton"),
          {theme:"outline",size:"large",text:"signin_with",shape:"rectangular"});
      };
      if (window.google?.accounts?.id) configureGoogle();
      else $("gisScript").addEventListener("load", configureGoogle, {once:true});
    } catch (_) { text("mode", "Unable to load activity configuration."); }
  }
  updateControls();
  init();
})();