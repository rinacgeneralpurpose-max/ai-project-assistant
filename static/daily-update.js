"use strict";
(() => {
  const $ = id => document.getElementById(id);
  let token = "", authorized = false, busy = false, generation = 0;
  let key = crypto.randomUUID(), step = 0, recognition = null;
  const fields = ["project_id", "update_text", "next_action", "concerned_person"];
  const questions = {
    "hi-IN": ["किस प्रोजेक्ट के बारे में अपडेट देना है? उसका Project ID बताइए।",
      "आज इस प्रोजेक्ट में क्या अपडेट है?", "अगला काम क्या है, और कब होने की उम्मीद है?",
      "इस काम के लिए संबंधित व्यक्ति कौन है?"],
    "en-IN": ["Which project is this update about? Please provide its Project ID.",
      "What is today's project update?", "What is the next action and when is it expected?",
      "Who is the concerned person?"]
  };
  const answers = {};
  const message = (id, value) => { $(id).textContent = String(value ?? ""); };
  function render() {
    const lang = $("language").value;
    $("question").textContent = questions[lang][step];
    $("answer").value = answers[fields[step]] || "";
    $("back").disabled = step === 0;
    $("next").textContent = step === fields.length - 1 ? "Review" : "Next";
    $("review").hidden = true;
    $("save").disabled = !authorized || busy;
  }
  function review() {
    $("review").hidden = false;
    const dl = $("summary"); dl.replaceChildren();
    for (let i = 0; i < fields.length; i++) {
      const dt = document.createElement("dt"), dd = document.createElement("dd");
      dt.textContent = questions[$("language").value][i];
      dd.textContent = answers[fields[i]] || "Not specified";
      dl.append(dt, dd);
    }
    $("save").disabled = !authorized || busy;
    message("saveStatus", authorized ? "Review carefully and confirm to save." :
      "Sign in as an authorized requester before saving.");
  }
  $("next").addEventListener("click", () => {
    answers[fields[step]] = $("answer").value.trim();
    if ((step === 0 || step === 1) && !answers[fields[step]]) {
      message("speechStatus", "Project ID and today's update are required."); return;
    }
    message("speechStatus", "");
    if (step === fields.length - 1) review();
    else { step++; render(); }
  });
  $("back").addEventListener("click", () => {
    if (step) { step--; render(); }
  });
  $("edit").addEventListener("click", () => { step = 0; render(); });
  $("language").addEventListener("change", render);
  $("signout").addEventListener("click", () => {
    generation++; token = ""; authorized = false;
    message("identity", "Not signed in"); $("signout").disabled = true;
    $("save").disabled = true; $("refresh").disabled = true;
    $("records").replaceChildren();
    if (window.google?.accounts?.id) window.google.accounts.id.disableAutoSelect();
  });
  async function api(path, method="GET", payload=null) {
    const controller = new AbortController();
    const timer = setTimeout(() => controller.abort(), 20000);
    try {
      const response = await fetch(path, {
        method, credentials:"same-origin", cache:"no-store", signal:controller.signal,
        headers: {"Accept":"application/json", ...(token ? {"Authorization":"Bearer "+token}:{}),
                  ...(method==="POST" ? {"Content-Type":"application/json"}:{})},
        ...(method==="POST" ? {body:JSON.stringify(payload)} : {})
      });
      const data = await response.json();
      if (!response.ok) throw new Error(
        response.status===503 ? "Daily update database is not configured." :
        response.status===403 ? "Account is not authorized." :
        response.status===409 ? "Update key was already used with different content." :
        "Operation failed ("+response.status+").");
      return data;
    } finally { clearTimeout(timer); }
  }
  $("save").addEventListener("click", async () => {
    if (!authorized || busy) return;
    busy = true; $("save").disabled = true;
    message("saveStatus", "Saving confirmed update...");
    const gen = generation;
    const payload = {...answers, idempotency_key:key,
      next_action_date:$("dueDate").value || null,
      source_language:$("language").value};
    try {
      const result = await api("/api/daily-updates", "POST", payload);
      if (gen !== generation) return;
      message("saveStatus", "Saved to database. Update ID: "+result.record.update_id+
        ". Separate Google Sheet export is not active.");
      key = crypto.randomUUID();
      for (const field of fields) delete answers[field];
      $("dueDate").value = ""; step = 0;
      await load();
      render();
    } catch (e) {
      if (gen===generation) message("saveStatus", e.message+
        " The same submission key is retained for safe retry.");
    } finally {
      busy = false; $("save").disabled = !authorized;
    }
  });
  async function load() {
    if (!authorized) return;
    const data = await api("/api/daily-updates?limit=50");
    const ul = $("records"); ul.replaceChildren();
    for (const r of data.records || []) {
      const li = document.createElement("li");
      li.textContent = [r.created_at, "Project: "+r.project_id, r.update_text,
        "Next: "+(r.next_action || "Not specified"),
        "Date: "+(r.next_action_date || "Not specified"),
        "Person: "+(r.concerned_person || "Not specified"),
        "ID: "+r.update_id].join("\n");
      ul.appendChild(li);
    }
    if (!data.records?.length) {
      const li = document.createElement("li"); li.textContent = "No saved updates yet.";
      ul.appendChild(li);
    }
  }
  $("refresh").addEventListener("click", () =>
    load().catch(e => message("saveStatus", e.message)));
  $("listen").addEventListener("click", () => {
    if (recognition) { recognition.stop(); return; }
    const Recognition = window.SpeechRecognition || window.webkitSpeechRecognition;
    if (!Recognition) {
      message("speechStatus", "Speech recognition unavailable. Type your answer or use Windows + H.");
      return;
    }
    if (!confirm("Browser dictation may send audio to the browser's speech provider. Start?")) return;
    const rec = new Recognition();
    rec.lang = $("language").value;
    rec.interimResults = false;
    rec.onresult = event => {
      const speech = Array.from(event.results).map(r=>r[0]?.transcript||"").join(" ");
      $("answer").value = [$("answer").value, speech].filter(Boolean).join(" ").slice(0,4000);
      message("speechStatus", "Transcript added. Verify before continuing.");
    };
    rec.onerror = event => message("speechStatus", "Speech error: "+event.error+
      ". Try Chrome/Edge or type the answer.");
    rec.onend = () => { recognition = null; $("listen").textContent = "Speak"; };
    recognition = rec; $("listen").textContent = "Stop";
    try { rec.start(); } catch (e) { recognition=null; $("listen").textContent="Speak";
      message("speechStatus", "Speech recognition could not start."); }
  });
  async function init() {
    render();
    try {
      const config = await api("/api/activity/config");
      message("state", "Daily update pilot: "+(config.enabled ? "activity auth available" :
        "workflow disabled")+". Project Master Sheets writes remain separate.");
      if (!config.google_client_id) {
        message("identity", "Google OAuth client is not configured."); return;
      }
      const setup = () => {
        if (!window.google?.accounts?.id) return false;
        window.google.accounts.id.initialize({
          client_id: config.google_client_id,
          callback: async response => {
            generation++; const gen=generation;
            token = response.credential || ""; authorized=false;
            if (!token) return;
            try {
              const me = await api("/api/activity/me");
              if (gen!==generation) return;
              authorized = (me.roles || []).includes("requester");
              message("identity", authorized ?
                "Verified requester. Ready to capture daily updates." :
                "Signed in, but requester permission is required.");
              $("signout").disabled=false;
              $("refresh").disabled=!authorized;
              $("save").disabled=!authorized;
              if (authorized) await load();
            } catch (e) {
              if (gen===generation) { authorized=false;
                message("identity", e.message); $("save").disabled=true; }
            }
          }
        });
        window.google.accounts.id.renderButton($("googleButton"),
          {theme:"outline",size:"large",text:"signin_with"});
        return true;
      };
      if (!setup()) $("gisScript").addEventListener("load", setup, {once:true});
    } catch (e) { message("state", "Unable to initialize: "+e.message); }
  }
  init();
})();