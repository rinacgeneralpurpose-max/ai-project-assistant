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
  let activeRecognition = null;
  // Reuses this page's verified Google ID token and durable activity API.
  // Guided updates do not get the token or mutate Sheets directly.
  const guidedAssistant = window.GuidedUpdate?.create({
    request: body => api("/api/activity/requests", "POST", body),
    canSubmit: () => hasIdentity() && role("requester") && !requestInFlight,
    onSubmitted: () => refresh()
  }) || null;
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
    guidedAssistant?.updateAuthorization();
    $("refresh").disabled = !hasIdentity();
    $("writerPreflight").disabled = !hasIdentity() || !role("applier");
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
    guidedAssistant?.reset();
    $("selectedPanel").hidden = true;
    $("queue").replaceChildren();
    $("details").replaceChildren(); $("changes").replaceChildren();
    $("events").replaceChildren();
    $("reviewNote").value = "";
    text("who", "Not signed in");
    text("submitStatus", "");
    text("writerPreflightStatus", "Writer readiness not checked in this session.");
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
        throw new Error("Service did not return JSON (HTTP " + response.status +
          "). Check Render service health and logs.");
      const body = await response.json();
      if (!response.ok) {
        if (response.status === 401 || response.status === 403)
          throw new Error("Google login expired or requester role not authorized (HTTP " +
            response.status + "). Sign in again and check the requester role.");
        if (response.status === 503)
          throw new Error("Submission service not configured (HTTP 503). Check Render activity workflow and database settings.");
        if (response.status === 409)
          throw new Error("Request conflict (HTTP 409). Check the exact Project ID in Project Master; it may be missing, duplicated, or changed.");
        if (response.status === 400)
          throw new Error("Invalid update (HTTP 400). Check the date, Project ID, notes, and changed fields.");
        throw new Error("Submission failed (HTTP " + response.status +
          "). Check Render logs. Do not assume the update was saved.");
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
  $("writerPreflight").addEventListener("click", async () => {
    if (!hasIdentity() || !role("applier")) return;
    const gen = generation;
    $("writerPreflight").disabled = true;
    text("writerPreflightStatus", "Checking Google Sheets writer identity and canary access (GET only)...");
    try {
      const result = await api("/api/activity/writer-preflight");
      if (gen !== generation) return;
      const checks = result.checks || {};
      const failing = Object.entries(checks)
        .filter(([name, pass]) => !pass &&
          !["sheets_write_switch"].includes(name))
        .map(([name]) => name);
      text("writerPreflightStatus", result.status === "pass" ?
        "Read-only writer preflight PASSED. This does not prove write permission or authorize enabling writes." :
        "Writer preflight incomplete: " + failing.join(", ") +
        ". No Google Sheets data was changed.");
    } catch (error) {
      if (gen === generation)
        text("writerPreflightStatus", error.message + ". No Google Sheets changes attempted.");
    } finally {
      if (gen === generation) updateControls();
    }
  });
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
  function speechError(error) {
    const reasons = {
      "not-allowed": "Microphone access was denied. Allow microphone access for this site in browser and Windows privacy settings.",
      "service-not-allowed": "The browser blocked its speech recognition service. Try Chrome or Edge, or Windows + H.",
      "audio-capture": "No working microphone was detected. Check the input device and Windows sound settings.",
      "network": "The browser speech service could not be reached. Brave may block this service; try Chrome, Edge, or Windows + H.",
      "no-speech": "No speech was detected. Check microphone input and try again.",
      "language-not-supported": "That recognition language is unsupported. Switch English/Hindi or use Windows + H.",
      "aborted": "Dictation was stopped."
    };
    return reasons[error] || "Speech recognition failed (" + String(error || "unknown") +
      "). Use Windows + H or type the notes.";
  }
  $("dictate").addEventListener("click", () => {
    if (activeRecognition) {
      activeRecognition.stop();
      return;
    }
    const Recognition = window.SpeechRecognition || window.webkitSpeechRecognition;
    if (!Recognition) {
      text("speechStatus", "This browser does not offer speech recognition. Select the notes field and press Windows + H.");
      return;
    }
    if (!window.confirm("Browser speech recognition may send audio to the browser provider. Begin dictation?"))
      return;
    let recognition;
    try {
      recognition = new Recognition();
      recognition.lang = $("voiceLanguage").value;
      recognition.interimResults = false;
      recognition.continuous = false;
      recognition.onstart = () => {
        activeRecognition = recognition;
        $("dictate").textContent = "Stop dictation";
        text("speechStatus", "Listening… speak into your microphone.");
      };
      recognition.onresult = event => {
        const heard = Array.from(event.results)
          .map(r => r[0]?.transcript || "").join(" ").trim();
        if (heard) {
          $("activityText").value = ($("activityText").value + " " + heard)
            .trim().slice(0,4000);
          $("activityText").dispatchEvent(new Event("input"));
          text("speechStatus", "Dictation inserted into activity notes; review the transcription before submitting.");
        }
      };
      recognition.onerror = event => {
        text("speechStatus", speechError(event.error));
      };
      recognition.onend = () => {
        if (activeRecognition === recognition) activeRecognition = null;
        $("dictate").textContent = "Dictate (optional)";
      };
      activeRecognition = recognition;
      $("dictate").textContent = "Stop dictation";
      text("speechStatus", "Starting microphone recognition…");
      recognition.start();
    } catch (error) {
      activeRecognition = null;
      $("dictate").textContent = "Dictate (optional)";
      text("speechStatus", "Cannot start browser dictation (" +
        String(error?.name || "unsupported") +
        "). Check microphone permission or use Windows + H.");
    }
  });
  async function init() {
    try {
      const config = await api("/api/activity/config", "GET", null, "");
      sheetsEnabled = config.sheets_writes_enabled === true;
      const missing = [];
      if (!config.google_client_id) missing.push("ACTIVITY_GOOGLE_CLIENT_ID");
      if (!config.database_configured) missing.push("ACTIVITY_DATABASE_URL");
      if (!config.requester_allowlist_configured) missing.push("ACTIVITY_REQUESTER_SUBJECTS");
      if (!config.reviewer_allowlist_configured) missing.push("ACTIVITY_REVIEWER_SUBJECTS");
      if (!config.enabled) missing.push("ACTIVITY_WORKFLOW_ENABLED=true");
      text("mode", config.enabled ?
        (sheetsEnabled ? "Controlled Sheets writing ENABLED — reviewed requests only" :
          "Activity queue enabled; Google Sheets writing DISABLED") :
        "Activity workflow is disabled until server configuration is completed.");
      text("setupHelp", missing.length ?
        "Render setup pending: " + missing.join(", ") +
        ". Configure values privately in Render; keep ACTIVITY_SHEETS_WRITE_ENABLED=false." :
        "Identity and database configuration are present. Google Sheets writes remain disabled unless separately authorized.");
      if (!config.google_client_id) {
        text("identityHelp", "Google Sign-In cannot appear until ACTIVITY_GOOGLE_CLIENT_ID is configured. Create a Google OAuth Web application client with this site's HTTPS origin.");
        return;
      }
      text("identityHelp", "Google Sign-In is available for verified identity enrollment. Signing in does not grant activity permissions.");
      let rendered = false;
      const configureGoogle = () => {
        if (rendered) return true;
        if (!window.google?.accounts?.id) return false;
        try {
          window.google.accounts.id.initialize({
            client_id: config.google_client_id,
            callback: async response => {
              clearSession();
              const gen = generation;
              idToken = response.credential || "";
              if (!idToken) return;
              try {
                const enrollment = await api("/api/activity/identity");
                if (gen !== generation) return;
                subject = enrollment.subject;
                text("who", "Verified Google subject: " + subject);
                text("identityHelp", "To authorize this account, copy its subject privately to the appropriate ACTIVITY_*_SUBJECTS allowlist in Render.");
                if (config.enabled && config.database_configured) {
                  try {
                    const me = await api("/api/activity/me");
                    if (gen !== generation) return;
                    roles = new Set(me.roles || []);
                    text("who", "Verified Google subject: " + subject +
                      " | Roles: " + [...roles].join(", "));
                    text("identityHelp", "Signed in with authorized activity roles. Your Google ID token remains in memory only.");
                    await refresh();
                  } catch (_) {
                    if (gen === generation)
                      text("identityHelp", "Google identity verified, but activity access is not enabled for this account. Configure its subject allowlist privately in Render.");
                  }
                }
                updateControls();
              } catch (_) {
                if (gen === generation) {
                  clearSession();
                  text("identityHelp", "Google identity verification failed. Check OAuth client ID, origin and browser privacy settings.");
                }
              }
            }
          });
          window.google.accounts.id.renderButton($("googleButton"),
            {theme:"outline",size:"large",text:"signin_with",shape:"rectangular"});
          rendered = true;
          return true;
        } catch (_) {
          text("identityHelp", "Google Sign-In could not initialize. Check OAuth origin and browser privacy settings.");
          return false;
        }
      };
      if (!configureGoogle()) {
        const script = $("gisScript");
        script.addEventListener("load", () => {
          if (!configureGoogle()) text("identityHelp", "Google Sign-In could not load. Check Brave Shields or try Chrome/Edge.");
        }, {once:true});
        script.addEventListener("error", () =>
          text("identityHelp", "Google Sign-In script was blocked. Check Brave Shields, network access or use Chrome/Edge."), {once:true});
        setTimeout(() => {
          if (!rendered)
            text("identityHelp", "Google Sign-In did not initialize. Check browser privacy settings or try Chrome/Edge.");
        }, 8000);
      }
    } catch (_) {
      text("mode", "Unable to load activity configuration.");
      text("setupHelp", "Check the service deployment and /api/activity/config endpoint.");
    }
  }
  updateControls();
  init();
})();