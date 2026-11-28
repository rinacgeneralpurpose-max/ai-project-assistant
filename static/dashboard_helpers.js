"use strict";
/* Pure read-only dashboard presentation helpers. Works in browser and Node. */
(function (root, factory) {
  const api = factory();
  if (typeof module === "object" && module.exports) module.exports = api;
  else root.DashboardHelpers = api;
})(typeof globalThis !== "undefined" ? globalThis : this, function () {
  const COLUMNS = Object.freeze(["Project ID", "Client", "Project Name", "Location",
    "Application", "Product", "Current Stage", "Opportunity Status", "Owner",
    "Latest Update", "Next Action", "Next Due Date", "Order Value INR", "Last Updated"]);
  const SEARCH_COLUMNS = COLUMNS;

  function parseDate(value) {
    const text = String(value ?? "").trim();
    let year, month, day;
    const iso = /^(\d{4})-(\d{1,2})-(\d{1,2})$/.exec(text);
    const regional = /^(\d{1,2})[\/-](\d{1,2})[\/-](\d{2}|\d{4})$/.exec(text);
    if (iso) {
      year = Number(iso[1]); month = Number(iso[2]); day = Number(iso[3]);
    } else if (regional) {
      day = Number(regional[1]); month = Number(regional[2]);
      year = Number(regional[3].length === 2 ? "20" + regional[3] : regional[3]);
    } else return null;
    if (year < 2000 || year > 2099 || month < 1 || month > 12 || day < 1 || day > 31)
      return null;
    const date = new Date(Date.UTC(year, month - 1, day));
    if (date.getUTCFullYear() !== year || date.getUTCMonth() !== month - 1 ||
        date.getUTCDate() !== day) return null;
    return date.getTime();
  }
  function parseInr(value) {
    const text = String(value ?? "").trim().toUpperCase().replace(/,/g, "")
      .replace(/[₹\s]/g, "");
    const match = /^(\d+(?:\.\d+)?)(CR|CRORE|L|LAC|LAKH|K)?$/.exec(text);
    if (!match) return null;
    const factor = ({CR:1e7,CRORE:1e7,L:1e5,LAC:1e5,LAKH:1e5,K:1e3})[match[2]] ?? 1;
    const number = Number(match[1]) * factor;
    return Number.isFinite(number) ? number : null;
  }
  function compareNullable(a, b, direction = 1) {
    if (a == null && b == null) return 0;
    if (a == null) return 1;
    if (b == null) return -1;
    return (a < b ? -1 : a > b ? 1 : 0) * direction;
  }
  function projectRows(records, filters = {}) {
    const search = String(filters.search ?? "").trim().toLocaleLowerCase();
    const matches = records.filter(p => {
      if (filters.stage && p["Current Stage"] !== filters.stage) return false;
      if (filters.owner && p["Owner"] !== filters.owner) return false;
      if (filters.status && p["Opportunity Status"] !== filters.status) return false;
      return !search || SEARCH_COLUMNS.some(key =>
        String(p[key] ?? "").toLocaleLowerCase().includes(search));
    });
    const order = filters.sort || "client_asc";
    const value = (p) => {
      switch (order) {
        case "due_asc": case "due_desc": return parseDate(p["Next Due Date"]);
        case "updated_desc": return parseDate(p["Last Updated"]);
        case "value_desc": return parseInr(p["Order Value INR"]);
        default: return String(p["Client"] ?? "").toLocaleLowerCase();
      }
    };
    const direction = ["due_desc", "updated_desc", "value_desc"].includes(order) ? -1 : 1;
    // Stable sort with deterministic ID tiebreaker. Unknown dates/values go last.
    return matches.map((item, index) => ({item, index})).sort((a, b) =>
      compareNullable(value(a.item), value(b.item), direction) || a.index - b.index)
      .map(row => row.item);
  }
  function actionRows(items, descending = false) {
    return items.map((item, index) => ({item, index})).sort((a, b) =>
      compareNullable(parseDate(a.item.next_due_date),
        parseDate(b.item.next_due_date), descending ? -1 : 1) ||
      a.index - b.index).map(row => row.item);
  }
  function actionLabel(item) {
    return [item.client, item.project_name, item.next_action,
      item.next_due_date, item.owner].filter(Boolean).join(" | ");
  }
  function activityLabel(item) {
    // Must match the actual Activity History tab schema, not placeholder labels.
    const keys = ["Timestamp", "Project ID", "Update Type", "Outcome / Summary",
      "Next Action", "Owner", "Due Date"];
    return keys.map(key => item[key]).filter(value =>
      value != null && String(value).trim()).join(" | ") || "Activity record has no display fields";
  }
  function csvCell(raw) {
    let value = String(raw ?? "");
    // Prevent formula execution in spreadsheet software, even with leading whitespace.
    if (/^[\s\u0000-\u001f]*[=+@-]/u.test(value)) value = "'" + value;
    return '"' + value.replace(/"/g, '""') + '"';
  }
  function csvProjects(records) {
    const rows = [COLUMNS, ...records.map(p => COLUMNS.map(column => p[column] ?? ""))];
    return "\uFEFF" + rows.map(row => row.map(csvCell).join(",")).join("\r\n");
  }
  return Object.freeze({
    COLUMNS, parseDate, parseInr, projectRows, actionRows, actionLabel,
    activityLabel, csvCell, csvProjects
  });
});
