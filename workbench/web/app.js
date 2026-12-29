/* 农帮首安装包工作台 — 无框架前端，所有动态文本均转义 */
const $ = (s) => document.querySelector(s);
const state = { status: null, catalog: null, manifest: null, devices: [], installed: new Set(), serial: "", busy: false };
const esc = (v) => String(v ?? "").replace(/[&<>"']/g, c => ({"&":"&amp;","<":"&lt;",">":"&gt;",'"':"&quot;","'":"&#39;"}[c]));
const shortSha = (s) => s ? s.slice(0, 12) + "…" : "—";
const fmtSize = (n) => !n ? "—" : n > 1048576 ? (n / 1048576).toFixed(1) + " MB" : Math.ceil(n / 1024) + " KB";

function toast(message, cls = "") {
  const el = $("#toast");
  el.textContent = message;
  el.className = "toast " + cls;
  clearTimeout(toast.timer);
  toast.timer = setTimeout(() => el.classList.add("hidden"), cls === "err" ? 7500 : 3800);
}
async function api(path, body) {
  let res;
  try {
    res = await fetch(path, body === undefined ? {} : { method: "POST", headers: { "Content-Type": "application/json" }, body: JSON.stringify(body) });
  } catch (e) {
    throw new Error("工作台本地服务没有响应，请确认启动窗口仍然打开。");
  }
  let data;
  try { data = await res.json(); } catch (e) { throw new Error("服务返回了无法解析的内容（HTTP " + res.status + "）"); }
  if (!res.ok || data.ok === false) throw new Error(data.error || data.message || ("请求失败（HTTP " + res.status + "）"));
  return data;
}
async function busyButton(btn, fn) {
  if (btn.disabled) return;
  const old = btn.innerHTML;
  btn.disabled = true;
  btn.innerHTML = '<span class="spinner"></span>' + (btn.dataset.busy || "处理中…");
  try { await fn(); } catch (e) { toast(e.message || String(e), "err"); } finally { btn.disabled = false; btn.innerHTML = old; }
}

async function loadStatus() {
  try {
    const s = await api("/api/status");
    state.status = s;
    const adb = $("#chip-adb");
    adb.textContent = s.adb.available ? "ADB 已就绪" : "未找到 ADB";
    adb.className = "chip " + (s.adb.available ? "good" : "bad");
    adb.title = s.adb.path || "请在设置中填写 adb.exe 路径";
    const mock = $("#chip-mock");
    mock.textContent = s.mock.running ? "模拟接口运行中 :" + s.mock.port : "模拟接口未启动";
    mock.className = "chip " + (s.mock.running ? "good" : "");
    $("#version-label").textContent = "工作台 v" + s.version;
    $("#footer-version").textContent = "v" + s.version;
    $("#data-dir").textContent = s.data_dir;
    $("#mock-port-label").textContent = s.mock.port;
    $("#repo-link").href = "https://github.com/" + s.config.repo;
    const c = s.config;
    $("#set-adb").value = c.adb_path || ""; $("#set-repo").value = c.repo; $("#set-branch").value = c.branch;
    $("#set-port").value = c.mock_port; $("#set-mirror").checked = !!c.mirror_enabled; $("#set-mirror-prefix").value = c.mirror_prefix || "";
  } catch (e) { $("#chip-adb").textContent = "本地服务异常"; $("#chip-adb").className = "chip bad"; toast(e.message, "err"); }
}
async function loadDevices(announce = false) {
  const sel = $("#device");
  const old = state.serial;
  try {
    const d = await api("/api/devices");
    state.devices = d.devices || [];
    if (!state.devices.length) sel.innerHTML = '<option value="">未发现设备（请检查 USB 调试授权）</option>';
    else sel.innerHTML = state.devices.map(x => `<option value="${esc(x.serial)}">${esc(x.model || "Android 设备")} · ${esc(x.serial)}${x.state === "device" ? "" : " · " + esc(x.state)}</option>`).join("");
    const usable = state.devices.filter(x => x.state === "device");
    state.serial = usable.some(x => x.serial === old) ? old : (usable[0]?.serial || "");
    sel.value = state.serial;
    const cur = state.devices.find(x => x.serial === state.serial);
    $("#device-meta").textContent = cur ? `${cur.brand || ""} ${cur.model || ""} · Android ${cur.android || "?"} (SDK ${cur.sdk || "?"}) · ${cur.serial}` : "没有处于 device 状态的设备。";
    if (state.serial) await loadInstalled(); else { state.installed = new Set(); renderCatalog(); }
    if (announce) toast(state.devices.length ? "已发现 " + state.devices.length + " 台设备" : "没有发现设备，请检查数据线或驱动", state.devices.length ? "ok" : "err");
  } catch (e) {
    sel.innerHTML = '<option value="">无法读取设备</option>';
    $("#device-meta").textContent = e.message;
    state.installed = new Set(); renderCatalog();
    if (announce) toast(e.message, "err");
  }
}
async function loadInstalled() {
  if (!state.serial) { state.installed = new Set(); return; }
  try { state.installed = new Set((await api("/api/device-packages?serial=" + encodeURIComponent(state.serial))).packages); }
  catch (e) { state.installed = new Set(); toast("读取设备已安装应用失败：" + e.message, "err"); }
  renderCatalog();
}
async function loadCatalog(refresh = false) {
  const box = $("#packages");
  if (refresh) box.innerHTML = '<div class="card"><span class="spinner"></span>正在从仓库刷新 catalog.json…</div>';
  try {
    const r = await api("/api/catalog" + (refresh ? "?refresh=1" : ""));
    state.catalog = r.catalog;
    $("#catalog-source").textContent = `清单来源：${r.source === "remote" ? "GitHub 最新提交" : r.source === "cache" ? "本地缓存" : "仓库工作副本"} · repo ${state.catalog.repo || ""} @ ${state.catalog.branch || ""}`;
    if (r.warning) toast("远程刷新失败，继续使用本地清单：" + r.warning, "err");
    renderCatalog();
    await renderPlugins();
  } catch (e) { box.innerHTML = `<div class="card"><b>读取仓库清单失败</b><p class="meta">${esc(e.message)}</p><p class="hint">请检查网络或在「设置」中确认仓库、分支及镜像；已克隆的完整仓库可直接离线使用。</p></div>`; }
}
function renderCatalog() {
  if (!state.catalog) return;
  const packages = state.catalog.packages || [];
  $("#packages").innerHTML = packages.map(p => {
    const installed = state.installed.has(p.package);
    const needsReplace = p.uninstall_first;
    return `<article class="card pkg" data-id="${esc(p.id)}">
      <div class="pkg-top"><span class="tag ${p.category === "extension" ? "blue" : "amber"}">${esc(p.category || "package")}</span><span class="version">v${esc(p.version)}</span></div>
      <h3>${esc(p.name)}</h3><p>${esc(p.description || "")}</p>
      <div><code>${esc(p.package)}</code></div>
      <div class="facts"><span>${fmtSize(p.size)}</span><span title="${esc(p.sha256)}">SHA-256 ${shortSha(p.sha256)}</span></div>
      <div class="pkg-actions">
        <button class="btn primary small btn-install" data-id="${esc(p.id)}" data-busy="安装中…">${installed ? "覆盖安装" : "安装到设备"}</button>
        ${installed ? `<button class="btn secondary small btn-launch" data-pkg="${esc(p.package)}">打开</button><button class="btn danger small btn-uninstall" data-pkg="${esc(p.package)}">卸载</button>` : ""}
        <span class="state ${installed ? "yes" : ""}">${installed ? "设备已安装" : "设备未安装"}</span>
      </div>
      ${needsReplace ? '<label class="meta"><input type="checkbox" class="allow-replace"> 允许卸载旧签名版本后安装（仅当与设备现有版本签名不同才需卸载，App 私有数据会清空；同签名则直接覆盖）</label>' : ""}
    </article>`;
  }).join("") || '<div class="card meta">清单里还没有安装包。</div>';
  document.querySelectorAll(".btn-install").forEach(b => b.onclick = () => busyButton(b, async () => {
    if (!state.serial) throw new Error("请先选择在线设备");
    const card = b.closest(".pkg"); const allow = !!card.querySelector(".allow-replace")?.checked;
    if (card.querySelector(".allow-replace") && !allow) throw new Error("请勾选允许替换旧签名版本");
    const r = await api("/api/install", { serial: state.serial, id: b.dataset.id, allow_replace: allow, launch: true });
    toast(r.message + "：" + r.package, "ok"); await loadInstalled();
  }));
  document.querySelectorAll(".btn-launch").forEach(b => b.onclick = () => busyButton(b, async () => { await api("/api/launch", { serial: state.serial, package: b.dataset.pkg }); toast("已发送启动请求：" + b.dataset.pkg, "ok"); }));
  document.querySelectorAll(".btn-uninstall").forEach(b => b.onclick = () => busyButton(b, async () => {
    if (!confirm("确认从当前设备卸载 " + b.dataset.pkg + "？应用本地数据会一并移除。")) return;
    const r = await api("/api/uninstall", { serial: state.serial, package: b.dataset.pkg });
    toast("卸载完成：" + b.dataset.pkg, "ok"); await loadInstalled();
  }));
}
async function renderPlugins() {
  const plugins = state.catalog?.plugins || [];
  $("#plugin-count").textContent = plugins.length;
  const roots = [];
  for (const summary of plugins) {
    let m = null, err = "";
    try { m = (await api("/api/plugins/" + encodeURIComponent(summary.id) + "/manifest")).manifest; } catch (e) { err = e.message; }
    const art = m?.artifacts || [];
    roots.push(`<article class="card plugin" data-plugin="${esc(summary.id)}">
      <span class="tag blue">extension · v${esc(m?.version || summary.version)}</span><h3>${esc(m?.name || summary.name)}</h3>
      <p class="lead">${esc(m?.description || summary.description || "")}</p>
      ${err ? `<p class="meta">无法读取扩展清单：${esc(err)}</p>` : `<ul class="art-list">${art.map(a => `<li><span><b>${esc(a.name || a.package)}</b><small>${esc(a.package)} · ${esc(a.version || "")}</small></span><span class="meta">${esc(a.uninstall_first ? "允许替换旧签名" : "安全覆盖")}</span></li>`).join("")}</ul>
      <div class="options">
        <label><input type="checkbox" class="opt-mock" checked> 同时启动本机模拟第三方接口（端口 18080）</label>
        <label><input type="checkbox" class="opt-reverse" checked> 建立 USB 反向代理（App 默认 127.0.0.1 接口可直接取数）</label>
        ${art.some(a => a.uninstall_first) ? '<label><input type="checkbox" class="opt-replace"> 允许替换旧签名应用（仅当设备现有版本签名不同才卸载重装，其私有数据会清空；同签名直接覆盖保留数据）</label>' : ""}
      </div>
      <button class="btn primary btn-deploy" data-busy="正在部署，请勿断开 USB…">一键部署到当前设备</button>`}
    </article>`);
  }
  $("#plugins").innerHTML = roots.join("") || '<div class="card meta">清单里还没有扩展插件。</div>';
  document.querySelectorAll(".btn-deploy").forEach(b => b.onclick = () => busyButton(b, async () => {
    if (!state.serial) throw new Error("请先选择一台在线设备");
    const card = b.closest(".plugin");
    const options = { start_mock: card.querySelector(".opt-mock").checked, adb_reverse: card.querySelector(".opt-reverse").checked, allow_replace: !!card.querySelector(".opt-replace")?.checked };
    const box = $("#deploy-result"); box.classList.remove("hidden"); box.innerHTML = '<h3><span class="spinner"></span>正在部署，安装期间请保持设备连接…</h3>';
    try {
      const r = await api("/api/plugins/" + encodeURIComponent(card.dataset.plugin) + "/deploy", { serial: state.serial, ...options });
      box.innerHTML = `<h3>${r.ok ? "部署完成" : "部署未全部成功"}</h3><div class="steps">${(r.steps || []).map(s => `<div class="step ${s.ok ? "" : "fail"}"><span class="mark">${s.ok ? "✓" : "!"}</span><div><b>${esc(s.name)}</b><pre>${esc(s.detail)}</pre></div></div>`).join("")}</div>`;
      toast(r.message, r.ok ? "ok" : "err"); await loadStatus(); await loadInstalled();
    } catch (e) { box.innerHTML = `<h3>部署未开始或已中止</h3><p class="meta">${esc(e.message)}</p>`; throw e; }
  }));
}
function bind() {
  document.querySelectorAll(".tab").forEach(t => t.onclick = () => {
    document.querySelectorAll(".tab").forEach(x => x.classList.toggle("active", x === t));
    document.querySelectorAll(".panel").forEach(p => p.classList.toggle("active", p.id === "tab-" + t.dataset.tab));
  });
  $("#device").onchange = async (e) => { state.serial = e.target.value; const cur = state.devices.find(x => x.serial === state.serial); $("#device-meta").textContent = cur ? `${cur.brand || ""} ${cur.model || ""} · Android ${cur.android || "?"} (SDK ${cur.sdk || "?"}) · ${cur.serial}` : ""; await loadInstalled(); };
  $("#btn-devices").onclick = (e) => busyButton(e.currentTarget, () => loadDevices(true));
  $("#btn-refresh-catalog").onclick = (e) => busyButton(e.currentTarget, () => loadCatalog(true));
  $("#btn-save-config").onclick = (e) => busyButton(e.currentTarget, async () => {
    const r = await api("/api/config", { adb_path: $("#set-adb").value.trim(), repo: $("#set-repo").value.trim(), branch: $("#set-branch").value.trim(), mock_port: Number($("#set-port").value), mirror_enabled: $("#set-mirror").checked, mirror_prefix: $("#set-mirror-prefix").value.trim() });
    toast("设置已保存", "ok"); state.catalog = null; await loadStatus(); await loadDevices();
  });
  $("#btn-mock-start").onclick = (e) => busyButton(e.currentTarget, async () => { const r = await api("/api/mock/start", {}); toast(r.message, "ok"); await loadStatus(); });
  $("#btn-mock-stop").onclick = (e) => busyButton(e.currentTarget, async () => { const r = await api("/api/mock/stop", {}); toast(r.message, "ok"); await loadStatus(); });
  $("#btn-mock-log").onclick = (e) => busyButton(e.currentTarget, async () => { const r = await api("/api/mock/log"); $("#mock-log").textContent = r.log || "暂无日志"; });
}
(async function init() {
  bind(); await loadStatus(); await Promise.all([loadCatalog(false), loadDevices(false)]);
  setInterval(async () => {
    if (state.busy) return;
    try { const s = await api("/api/status"); const m = $("#chip-mock"); m.textContent = s.mock.running ? "模拟接口运行中 :" + s.mock.port : "模拟接口未启动"; m.className = "chip " + (s.mock.running ? "good" : ""); } catch (_) {}
  }, 8000);
})();
