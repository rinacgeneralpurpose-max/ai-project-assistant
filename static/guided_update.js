"use strict";
/* Phase 4 v1: predictable bilingual conversational update capture.
 * Voice is an optional browser convenience. No client-side LLM, no stored
 * tokens, no direct Sheet writes, and no automatic submit.
 */
(function () {
  const FIELDS = Object.freeze({
    "Current Stage": "stage",
    "Opportunity Status": "status",
    "Latest Update": "latest",
    "Next Action": "action",
    "Next Due Date": "date"
  });
  const COPY = {
    "hi-IN": {
      start: "नमस्ते। मैं आपका प्रोजेक्ट अपडेट तैयार करूँगी। शुरू करें दबाइए।",
      project: "सबसे पहले प्रोजेक्ट का सटीक Project ID बताइए।",
      notes: "इस प्रोजेक्ट में क्या हुआ? पूरी जानकारी बताइए, मैं उसे नोट्स में रखूँगी।",
      field: "अब बताइए किस फ़ील्ड में बदलाव प्रस्तावित करना है। सूची से चुनिए।",
      value: "इस फ़ील्ड का नया मान बताइए। तारीख के लिए दिन/महीना/साल लिखिए।",
      review: "मैंने आपके अपडेट का सारांश तैयार कर लिया है। जाँचकर ही समीक्षा के लिए भेजिए।",
      sent: "मैंने अपडेट स्वतंत्र समीक्षा के लिए भेज दिया है। Google Sheets में कुछ नहीं बदला है।",
      unavailable: "ब्राउज़र में आवाज़ पहचानने की सुविधा उपलब्ध नहीं है। जवाब लिखिए या Windows + H इस्तेमाल कीजिए।",
      error: "आवाज़ पहचानने में समस्या आई है। Chrome या Edge पर कोशिश कीजिए, या जवाब लिखिए।",
      female: "इस भाषा में पहचानी हुई महिला आवाज़ नहीं मिली। मैं अपना जवाब लिखकर दिखाऊँगी।",
      noauth: "जमा करने के लिए Google से requester खाते में साइन इन करना होगा।",
      validation: "कृपया सही जानकारी भरिए।",
      choose: "कृपया सूची से फ़ील्ड चुनिए।",
      due: "तारीख DD/MM/YYYY या YYYY-MM-DD के सही रूप में भरिए।",
      confirm: "क्या यह अपडेट PostgreSQL में स्वतंत्र समीक्षा के लिए दर्ज कर दूँ? Google Sheets में कोई बदलाव नहीं होगा।",
      pending: "अनुरोध भेज रही हूँ। दोबारा क्लिक मत कीजिए।",
      retry: "अनुरोध की पुष्टि नहीं हुई। बिना बदलाव के दोबारा भेजने पर वही अनुरोध ID इस्तेमाल होगी।",
      manual: "आवाज़ से लिखा हुआ जवाब जाँचिए, फिर अगला दबाइए।"
    },
    "en-IN": {
      start: "Hello. I will help you prepare a project update. Select Start.",
      project: "Please tell me the exact Project ID.",
      notes: "What happened on this project? Tell me the details for the activity notes.",
      field: "Choose which project field you want to propose changing.",
      value: "Enter the proposed value. For dates use day/month/year.",
      review: "I have prepared your update summary. Check every detail before submitting for independent review.",
      sent: "I submitted your update for independent review. Google Sheets was not changed.",
      unavailable: "Speech recognition is not available in this browser. Type your reply or use Windows + H.",
      error: "Speech recognition failed. Try Chrome or Edge or type your reply.",
      female: "No identifiable female voice is available in this language. I will show my replies in text.",
      noauth: "Sign in with an authorized Google requester account before submitting.",
      validation: "Please enter a valid answer.",
      choose: "Please choose a field from the list.",
      due: "Use a valid date in DD/MM/YYYY or YYYY-MM-DD format.",
      confirm: "Submit this update to PostgreSQL for independent review? Google Sheets will not change.",
      pending: "Submitting now. Do not send it again.",
      retry: "Submission could not be confirmed. Retrying unchanged data will reuse the same request ID.",
      manual: "Check the recognized words, then select Next."
    }
  };
  const FEMALE_VOICES = /\b(swara|heera|neerja|kalpana|kavya|aditi|lekha|veena|priya|raveena|sangeeta|zira|jenny|aria|samantha|susan|female)\b/i;
  const $ = id => document.getElementById(id);
  const put = (id, value) => { $(id).textContent = String(value ?? ""); };
  function append(parent, label, value) {
    const div = document.createElement("div");
    const dt = document.createElement("dt");
    const dd = document.createElement("dd");
    dt.textContent = label;
    dd.textContent = value;
    div.appendChild(dt); div.appendChild(dd); parent.appendChild(div);
  }
  function normalizeDue(raw) {
    const text = String(raw ?? "").trim();
    const iso = /^(\d{4})-(\d{2})-(\d{2})$/.exec(text);
    const local = /^(\d{1,2})[\/-](\d{1,2})[\/-](\d{4})$/.exec(text);
    if (!iso && !local) return null;
    const day = +(iso ? iso[3] : local[1]);
    const month = +(iso ? iso[2] : local[2]);
    const year = +(iso ? iso[1] : local[3]);
    if (year < 2000 || year > 2099 || month < 1 || month > 12) return null;
    const date = new Date(Date.UTC(year, month - 1, day));
    if (date.getUTCFullYear() !== year ||
        date.getUTCMonth() !== month - 1 || date.getUTCDate() !== day) return null;
    return String(day).padStart(2, "0") + "/" +
      String(month).padStart(2, "0") + "/" + year;
  }
  function create({request, canSubmit, onSubmitted}) {
    let step = "idle";
    let projectId = "";
    let transcript = "";
    let pendingField = "";
    let changes = {};
    let requestId = null;
    let inFlight = false;
    let recognition = null;
    let alive = 0;
    let responseText = "";
    const lang = () => $("guideLanguage").value === "en-IN" ? "en-IN" : "hi-IN";
    const copy = key => COPY[lang()][key];
    function cancelVoice() {
      if (recognition) {
        const old = recognition;
        recognition = null;
        try { old.abort?.(); } catch (_) { /* best effort */ }
      }
      $("guideMic").textContent = "Microphone";
      try { window.speechSynthesis?.cancel(); } catch (_) { /* best effort */ }
    }
    function speak() {
      if (!responseText || !window.speechSynthesis ||
          typeof window.SpeechSynthesisUtterance !== "function") {
        put("guideStatus", copy("female"));
        return;
      }
      const voices = window.speechSynthesis.getVoices?.() || [];
      const wanted = lang().slice(0, 2).toLowerCase();
      const female = voices.find(v => String(v.lang).toLowerCase().startsWith(wanted) &&
        FEMALE_VOICES.test(v.name || ""));
      if (!female) {
        put("guideStatus", copy("female"));
        return;
      }
      const utterance = new window.SpeechSynthesisUtterance(responseText);
      utterance.lang = lang();
      utterance.voice = female;
      utterance.rate = 0.95;
      window.speechSynthesis.cancel();
      window.speechSynthesis.speak(utterance);
    }
    function prompt(key) {
      responseText = copy(key);
      put("guidePrompt", responseText);
    }
    function render() {
      $("guideAnswerRow").hidden = !["project","notes","value"].includes(step);
      $("guideFieldRow").hidden = step !== "field";
      $("guideReview").hidden = step !== "review";
      $("guideNext").disabled = !["project","notes","field","value"].includes(step) || inFlight;
      $("guideMic").disabled = $("guideAnswerRow").hidden || inFlight;
      $("guideStart").disabled = step !== "idle";
      $("guideAdd").disabled = step !== "review" ||
        Object.keys(changes).length >= Object.keys(FIELDS).length || inFlight;
      $("guideConfirm").disabled = step !== "review" || !canSubmit() || inFlight;
      $("guideReset").disabled = inFlight;
      if (step === "review") {
        const details = $("guideSummary");
        details.replaceChildren();
        append(details, "Project ID", projectId);
        append(details, "Activity notes", transcript);
        Object.entries(changes).forEach(([field, value]) => append(details, field, value));
        if (!canSubmit()) put("guideStatus", copy("noauth"));
      }
    }
    function show(key) { prompt(key); render(); }
    function reset() {
      alive++;
      cancelVoice();
      step = "idle"; projectId = ""; transcript = ""; pendingField = "";
      changes = {}; requestId = null; inFlight = false;
      $("guideAnswer").value = "";
      $("guideField").value = "";
      $("guideSummary").replaceChildren();
      put("guideStatus", "");
      show("start");
    }
    function transition(newStep, key, initial = "") {
      cancelVoice();
      step = newStep;
      $("guideAnswer").value = initial;
      put("guideStatus", "");
      show(key);
    }
    function next() {
      const input = $("guideAnswer").value.trim();
      if (step === "project") {
        if (!input || input.length > 100) { put("guideStatus", copy("validation")); return; }
        projectId = input;
        transition("notes", "notes");
      } else if (step === "notes") {
        if (!input || input.length > 4000) { put("guideStatus", copy("validation")); return; }
        transcript = input;
        transition("field", "field");
      } else if (step === "field") {
        const field = $("guideField").value;
        if (!Object.hasOwn(FIELDS, field)) { put("guideStatus", copy("choose")); return; }
        pendingField = field;
        transition("value", "value", changes[field] || "");
      } else if (step === "value") {
        if (!input || input.length > 1000) { put("guideStatus", copy("validation")); return; }
        const value = pendingField === "Next Due Date" ? normalizeDue(input) : input;
        if (!value) { put("guideStatus", copy("due")); return; }
        changes[pendingField] = value;
        requestId = null;
        transition("review", "review");
      }
    }
    async function submit() {
      if (step !== "review" || inFlight || !canSubmit()) {
        put("guideStatus", copy("noauth")); return;
      }
      if (!window.confirm(copy("confirm"))) return;
      if (!requestId) {
        if (!window.crypto?.randomUUID) {
          put("guideStatus", "Secure request ID generation is unavailable."); return;
        }
        requestId = window.crypto.randomUUID();
      }
      const body = {project_id: projectId, transcript,
        changes: {...changes}, idempotency_key: requestId};
      const gen = alive;
      inFlight = true;
      put("guideStatus", copy("pending"));
      render();
      try {
        const result = await request(body);
        if (gen !== alive) return;
        if (!result || typeof result.submission_id !== "string" ||
            !["pending_review","approved","rejected","conflict"].includes(result.status))
          throw new Error("Invalid server response");
        step = "sent";
        put("guideStatus", copy("sent") + "  ID: " + result.submission_id);
        show("sent");
        try { await onSubmitted?.(); } catch (_) { /* submission already saved */ }
      } catch (error) {
        if (gen === alive)
          put("guideStatus", copy("retry") + " " + String(error?.message || ""));
      } finally {
        if (gen === alive) {
          inFlight = false;
          render();
        }
      }
    }
    function dictate() {
      if (recognition) { cancelVoice(); return; }
      if (!["project","notes","value"].includes(step)) return;
      const Recognition = window.SpeechRecognition || window.webkitSpeechRecognition;
      if (!Recognition) { put("guideStatus", copy("unavailable")); return; }
      if (!window.confirm(lang() === "hi-IN"
        ? "ब्राउज़र आपकी आवाज़ स्पीच सेवा को भेज सकता है। रिकॉर्डिंग शुरू करूँ?"
        : "The browser may send your audio to its speech service. Start dictation?")) return;
      try {
        const rec = new Recognition();
        rec.lang = lang(); rec.interimResults = false; rec.continuous = false;
        const thisStep = step;
        rec.onresult = event => {
          if (recognition !== rec || step !== thisStep) return;
          const answer = Array.from(event.results)
            .map(r => r[0]?.transcript || "").join(" ").trim();
          if (answer) {
            $("guideAnswer").value = (thisStep === "notes" &&
              $("guideAnswer").value.trim() ?
              $("guideAnswer").value.trim() + " " : "") + answer;
            put("guideStatus", copy("manual"));
          }
        };
        rec.onerror = event => {
          if (recognition !== rec) return;
          put("guideStatus", copy("error") +
            " (" + String(event.error || "unknown") + ")");
        };
        rec.onend = () => {
          if (recognition === rec) recognition = null;
          $("guideMic").textContent = "Microphone";
        };
        recognition = rec;
        $("guideMic").textContent = "Stop microphone";
        rec.start();
      } catch (_) {
        recognition = null;
        $("guideMic").textContent = "Microphone";
        put("guideStatus", copy("error"));
      }
    }
    $("guideStart").addEventListener("click", () => {
      if (step === "idle") transition("project", "project");
    });
    $("guideNext").addEventListener("click", next);
    $("guideAdd").addEventListener("click", () => {
      if (step === "review" && Object.keys(changes).length < Object.keys(FIELDS).length)
        transition("field", "field");
    });
    $("guideReset").addEventListener("click", reset);
    $("guideConfirm").addEventListener("click", submit);
    $("guideMic").addEventListener("click", dictate);
    $("guideSpeak").addEventListener("click", speak);
    $("guideLanguage").addEventListener("change", () => {
      cancelVoice();
      if (step === "idle") show("start");
      else if (step === "review") show("review");
      else if (step === "sent") show("sent");
      else show(step);
    });
    reset();
    return {reset, updateAuthorization: render};
  }
  window.GuidedUpdate = Object.freeze({create, normalizeDue});
})();
