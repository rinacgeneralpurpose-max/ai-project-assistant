"use strict";
const test = require("node:test");
const assert = require("node:assert/strict");
const H = require("../static/dashboard_helpers.js");

const projects = [
  {"Project ID":"1",Client:"Zulu Pharma","Project Name":"Site B",Location:"Indore",
    "Current Stage":"Civil","Opportunity Status":"Open",Owner:"Asha",
    "Next Due Date":"10/12/2026","Last Updated":"27/11/2026",
    "Order Value INR":"1.5 CR"},
  {"Project ID":"2",Client:"Alpha Pharma","Project Name":"Site A",Location:"Bhopal",
    "Current Stage":"Design","Opportunity Status":"Won",Owner:"Asha",
    "Next Due Date":"02/12/2026","Last Updated":"28/11/2026",
    "Order Value INR":"60 LAC"},
  {"Project ID":"3",Client:"Beta Food","Project Name":"Site C",Location:"Pithampur",
    "Current Stage":"Civil","Opportunity Status":"Open",Owner:"Ravi",
    "Next Due Date":"N/A","Last Updated":"N/A",
    "Order Value INR":"Unknown"}
];

test("strict ISO and Indian-formatted dates are parsed consistently", () => {
  assert.equal(H.parseDate("2/12/2026"), H.parseDate("2026-12-02"));
  assert.equal(H.parseDate("02-12-26"), H.parseDate("2026-12-02"));
  assert.equal(H.parseDate("29/02/2028"), Date.UTC(2028, 1, 29));
  for (const invalid of ["31/02/2026","29/02/2026","2026-13-01","not a date","01/01/1999"])
    assert.equal(H.parseDate(invalid), null);
});

test("order values with Indian lakh/crore notation are comparable", () => {
  assert.equal(H.parseInr("1.5 CR"), 15000000);
  assert.equal(H.parseInr("60 LAC"), 6000000);
  assert.equal(H.parseInr("₹1,50,000"), 150000);
  assert.equal(H.parseInr("N/A"), null);
});

test("filters combine free-text, stage, owner and opportunity status", () => {
  const items = H.projectRows(projects, {search:"Pithampur",stage:"Civil",owner:"Ravi",status:"Open"});
  assert.deepEqual(items.map(x => x["Project ID"]), ["3"]);
  assert.equal(H.projectRows(projects,{status:"Won"}).length, 1);
  assert.equal(H.projectRows(projects,{search:"not-present"}).length, 0);
});

test("project sorting orders known due dates and keeps missing dates last", () => {
  assert.deepEqual(H.projectRows(projects,{sort:"due_asc"}).map(x=>x["Project ID"]),["2","1","3"]);
  assert.deepEqual(H.projectRows(projects,{sort:"due_desc"}).map(x=>x["Project ID"]),["1","2","3"]);
  assert.deepEqual(H.projectRows(projects,{sort:"client_asc"}).map(x=>x["Project ID"]),["2","3","1"]);
  assert.deepEqual(H.projectRows(projects,{sort:"value_desc"}).map(x=>x["Project ID"]),["1","2","3"]);
  assert.deepEqual(H.projectRows(projects,{sort:"updated_desc"}).map(x=>x["Project ID"]),["2","1","3"]);
});

test("project sorting does not mutate project order", () => {
  const original = projects.map(x=>x["Project ID"]);
  H.projectRows(projects,{sort:"due_asc"});
  assert.deepEqual(projects.map(x=>x["Project ID"]),original);
});

test("action lists order Indian date strings and preserve input", () => {
  const items=[{next_due_date:"20/12/2026",client:"A"},
    {next_due_date:"02/12/2026",client:"B"},{next_due_date:"",client:"C"}];
  assert.deepEqual(H.actionRows(items).map(x=>x.client),["B","A","C"]);
  assert.deepEqual(items.map(x=>x.client),["A","B","C"]);
  assert.equal(H.actionLabel({client:"X",project_name:"Y",next_action:"Call"}),
    "X | Y | Call");
});

test("activity summaries use actual Activity History headers", () => {
  const label=H.activityLabel({"Timestamp":"2026-11-29T10:00:00",
    "Project ID":"1","Update Type":"Client call",
    "Outcome / Summary":"Proposal requested","Next Action":"Send offer",
    "Owner":"Asha","Due Date":"02/12/2026"});
  assert.match(label,/Client call/);
  assert.match(label,/Proposal requested/);
  assert.match(label,/Send offer/);
  assert.doesNotMatch(label,/undefined/);
  assert.equal(H.activityLabel({}),"Activity record has no display fields");
});

test("CSV sanitizes formula-like values and quotes text correctly", () => {
  for (const raw of ["=1+1","+SUM(A1:A2)","-HYPERLINK()","@SUM()","  =1+2","\t+1"])
    assert.ok(H.csvCell(raw).includes("'"),raw);
  assert.equal(H.csvCell('A "quoted" cell'),'"A ""quoted"" cell"');
  assert.equal(H.csvCell("normal"),'"normal"');
  assert.equal(H.csvCell(null),'""');
});

test("CSV exports correct 14-column schema without modifying input", () => {
  const text=H.csvProjects([projects[0]]);
  assert.ok(text.startsWith("\uFEFF"));
  assert.ok(text.includes('"Order Value INR"'));
  assert.ok(text.includes('"Zulu Pharma"'));
  assert.ok(text.includes("\r\n"));
  assert.equal(H.COLUMNS.length,14);
  assert.equal(projects[0]["Client"],"Zulu Pharma");
});
