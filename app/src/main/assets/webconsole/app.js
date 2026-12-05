const state = {
  token: localStorage.getItem("tolbaprint_session_token") || "",
  selectedPrinterId: "",
  selectedFilePath: "",
  pollTimer: null
};

const ui = {
  healthDot: document.getElementById("health-dot"),
  healthText: document.getElementById("health-text"),
  pairingInfo: document.getElementById("pairing-info"),
  printers: document.getElementById("printers"),
  files: document.getElementById("files"),
  jobs: document.getElementById("jobs"),
  status: document.getElementById("printer-status"),
  capabilities: document.getElementById("printer-capabilities"),
  diagnostics: document.getElementById("printer-diagnostics"),
  selectedPrinterTitle: document.getElementById("selected-printer-title"),
  selectedPrinterSummary: document.getElementById("selected-printer-summary"),
  printPrinterId: document.getElementById("print-printer-id"),
  printFilePath: document.getElementById("print-file-path"),
  printResult: document.getElementById("print-result"),
  uploadResult: document.getElementById("upload-result"),
  overviewPrinters: document.getElementById("overview-printers"),
  overviewOnline: document.getElementById("overview-online"),
  overviewJobs: document.getElementById("overview-jobs"),
  overviewActive: document.getElementById("overview-active"),
  jobsSummary: document.getElementById("jobs-summary")
};

async function api(path, options = {}) {
  const headers = Object.assign({}, options.headers || {});
  if (!headers["Content-Type"] && options.body && !(options.body instanceof Blob) && !(options.body instanceof ArrayBuffer)) {
    headers["Content-Type"] = "application/json";
  }
  if (state.token) headers["Authorization"] = `Bearer ${state.token}`;
  const response = await fetch(path, { ...options, headers });
  const text = await response.text();
  let json = null;
  try { json = JSON.parse(text); } catch { json = null; }
  return { ok: response.ok, status: response.status, json, raw: text };
}

function setHealth(ok, text) {
  ui.healthDot.style.background = ok ? "var(--ok)" : "var(--warn)";
  ui.healthDot.style.boxShadow = ok ? "0 0 0 6px rgba(62,213,169,0.12)" : "0 0 0 6px rgba(255,187,92,0.12)";
  ui.healthText.textContent = text;
}

function setOverview(data) {
  ui.overviewPrinters.textContent = data.printersTotal ?? "--";
  ui.overviewOnline.textContent = data.printersOnline ?? "--";
  ui.overviewJobs.textContent = data.jobsTotal ?? "--";
  ui.overviewActive.textContent = data.jobsActive ?? "--";
}

function safe(v) {
  return v === null || v === undefined || v === "" ? "—" : String(v);
}

function summaryTile(label, value) {
  const div = document.createElement("div");
  div.className = "summary-tile";
  div.innerHTML = `<span>${label}</span><strong>${safe(value)}</strong>`;
  return div;
}

async function checkHealth() {
  const [health, overview] = await Promise.all([api("/api/health"), api("/api/overview")]);
  if (!health.ok || !health.json) {
    setHealth(false, "Service unreachable");
    return;
  }
  const running = !!health.json.running;
  setHealth(running, running ? "Service running" : "Service stopped");
  if (overview.ok && overview.json) setOverview(overview.json);
}

async function startPairing() {
  const result = await api("/api/pair/start", { method: "POST" });
  if (!result.ok || !result.json) {
    ui.pairingInfo.textContent = "Failed to generate pairing code.";
    return;
  }
  // Security fix (S-4): the service no longer returns the pairing code over the
  // network. The code is displayed only on the phone's own Web Service settings
  // screen — direct the user there and show the rotation expiry.
  ui.pairingInfo.textContent = `Pairing code rotated. Read the code from the TolbaPrint app: Settings > Web Service (expires ${new Date(result.json.expiresAt).toLocaleTimeString()}).`;
}

async function createSession() {
  const code = document.getElementById("pairing-code").value.trim();
  const result = await api("/api/session", {
    method: "POST",
    body: JSON.stringify({ pairingCode: code })
  });
  if (!result.ok || !result.json || !result.json.token) {
    ui.pairingInfo.textContent = "Pairing failed. Verify code and retry.";
    return;
  }
  state.token = result.json.token;
  localStorage.setItem("tolbaprint_session_token", state.token);
  ui.pairingInfo.textContent = "Session created.";
  await Promise.all([loadPrinters(), loadFiles(), loadJobs(), checkHealth()]);
}

function printerCard(printer) {
  const li = document.createElement("li");
  li.className = "printer-card";
  li.innerHTML = `
    <div class="printer-card-top">
      <strong>${safe(printer.name)}</strong>
      <span class="badge ${printer.onlineTruth && printer.onlineTruth.toLowerCase().includes("online") ? "good" : "warn"}">${safe(printer.onlineTruth || printer.status)}</span>
    </div>
    <div class="small muted">${safe(printer.vendorProfile)} • ${safe(printer.vendor)} ${safe(printer.model)}</div>
    <div class="small mono">${safe(printer.ip)} • ${safe(printer.endpointClassification)}</div>
    <div class="small">${safe(printer.smartRecommendation)}</div>
  `;
  li.addEventListener("click", () => selectPrinter(printer.id));
  return li;
}

async function loadPrinters() {
  const result = await api("/api/printers");
  if (!result.ok || !result.json) {
    ui.printers.innerHTML = "<li>Unable to load printers. Pair first.</li>";
    return;
  }
  const printers = result.json.printers || [];
  ui.printers.innerHTML = "";
  printers.forEach((printer) => ui.printers.appendChild(printerCard(printer)));
  if (!printers.length) ui.printers.innerHTML = "<li>No printers discovered yet.</li>";
}

async function selectPrinter(printerId) {
  state.selectedPrinterId = printerId;
  ui.printPrinterId.value = printerId;
  const snapshotRes = await api(`/api/printers/${printerId}/snapshot`);
  if (!snapshotRes.ok || !snapshotRes.json) return;
  const printer = snapshotRes.json.printer || {};
  ui.selectedPrinterTitle.textContent = `${safe(printer.name)} • ${safe(printer.id)}`;
  ui.selectedPrinterSummary.innerHTML = "";
  [
    ["Profile", printer.vendorProfile],
    ["Model", `${safe(printer.vendor)} ${safe(printer.model)}`],
    ["Status", printer.onlineTruth || printer.status],
    ["Endpoint", `${safe(printer.endpointHost)}:${safe(printer.endpointPort)}`],
    ["Capability truth", printer.capabilityTruth],
    ["Recommended", snapshotRes.json.recommendedProtocol]
  ].forEach(([label, value]) => ui.selectedPrinterSummary.appendChild(summaryTile(label, value)));

  const [statusRes, capsRes, diagRes] = await Promise.all([
    api(`/api/printers/${printerId}/status`),
    api(`/api/printers/${printerId}/capabilities`),
    api(`/api/printers/${printerId}/diagnostics`)
  ]);
  ui.status.textContent = statusRes.json ? JSON.stringify(statusRes.json, null, 2) : "Unavailable";
  ui.capabilities.textContent = capsRes.json ? JSON.stringify(capsRes.json, null, 2) : "Unavailable";
  ui.diagnostics.textContent = diagRes.json ? JSON.stringify(diagRes.json, null, 2) : "Unavailable";
}

async function loadFiles() {
  const result = await api("/api/files");
  if (!result.ok || !result.json) {
    ui.files.innerHTML = "<li>Unable to load files. Pair first.</li>";
    return;
  }
  const files = result.json.files || [];
  ui.files.innerHTML = "";
  files.forEach((file) => {
    const li = document.createElement("li");
    li.innerHTML = `<strong>${file.name}</strong><br/><span class="mono small">${file.path}</span><br/><span class="small muted">${Math.round((file.sizeBytes || 0) / 1024)} KB</span>`;
    li.addEventListener("click", () => {
      state.selectedFilePath = file.path;
      ui.printFilePath.value = file.path;
    });
    ui.files.appendChild(li);
  });
  if (!files.length) ui.files.innerHTML = "<li>No local files found.</li>";
}

async function uploadFile() {
  const input = document.getElementById("upload-file");
  const file = input.files && input.files[0];
  if (!file) {
    ui.uploadResult.textContent = "Choose a file first.";
    return;
  }
  const body = await file.arrayBuffer();
  const result = await api("/api/upload", {
    method: "POST",
    headers: { "x-filename": file.name },
    body
  });
  if (!result.ok || !result.json) {
    ui.uploadResult.textContent = `Upload failed (${result.status}).`;
    return;
  }
  ui.uploadResult.textContent = `Uploaded: ${result.json.path}`;
  ui.printFilePath.value = result.json.path;
  await loadFiles();
}

async function submitPrint() {
  const payload = {
    printerId: ui.printPrinterId.value.trim(),
    filePath: ui.printFilePath.value.trim(),
    copies: Number(document.getElementById("print-copies").value || 1),
    pageRange: document.getElementById("print-range").value.trim() || "All"
  };
  const result = await api("/api/print", {
    method: "POST",
    body: JSON.stringify(payload)
  });
  if (!result.ok || !result.json) {
    ui.printResult.textContent = `Print failed (${result.status}). ${result.json?.message || ""}`;
    return;
  }
  ui.printResult.textContent = `Submitted job ${result.json.jobId} (trace ${result.json.traceId})`;
  await loadJobs();
}

async function loadJobs() {
  const result = await api("/api/jobs/stream");
  if (!result.ok || !result.json) {
    ui.jobs.innerHTML = "<li>Unable to load jobs.</li>";
    return;
  }
  const jobs = result.json.jobs || [];
  const summary = result.json.summary || {};
  ui.jobsSummary.innerHTML = "";
  [["Total", summary.total], ["Active", summary.active], ["Completed", summary.completed], ["Failed", summary.failed]].forEach(([label, value]) => {
    ui.jobsSummary.appendChild(summaryTile(label, value));
  });
  ui.jobs.innerHTML = "";
  jobs.slice(0, 50).forEach((job) => {
    const li = document.createElement("li");
    li.className = "job-card";
    li.innerHTML = `
      <div class="printer-card-top">
        <strong>${safe(job.documentName)}</strong>
        <span class="badge ${String(job.lifecycleState || job.status).toLowerCase().includes("fail") ? "danger" : "good"}">${safe(job.lifecycleState || job.status)}</span>
      </div>
      <div class="small muted">${safe(job.printerName)} • ${safe(job.protocol || job.transport)} • ${safe(job.fileType)}</div>
      <div class="small mono">${safe(job.id)} • ${safe(job.traceId)}</div>
      <div class="small">${safe(job.message)}</div>
    `;
    ui.jobs.appendChild(li);
  });
  if (!jobs.length) ui.jobs.innerHTML = "<li>No jobs yet.</li>";
}

function bind() {
  document.getElementById("start-pairing").addEventListener("click", startPairing);
  document.getElementById("create-session").addEventListener("click", createSession);
  document.getElementById("refresh-printers").addEventListener("click", loadPrinters);
  document.getElementById("refresh-files").addEventListener("click", loadFiles);
  document.getElementById("refresh-jobs").addEventListener("click", loadJobs);
  document.getElementById("upload-btn").addEventListener("click", uploadFile);
  document.getElementById("submit-print").addEventListener("click", submitPrint);
}

async function bootstrap() {
  bind();
  await checkHealth();
  if (state.token) {
    await Promise.all([loadPrinters(), loadFiles(), loadJobs()]);
  }
  if (state.pollTimer) clearInterval(state.pollTimer);
  state.pollTimer = setInterval(() => {
    loadJobs();
    checkHealth();
  }, 4000);
}

bootstrap();
