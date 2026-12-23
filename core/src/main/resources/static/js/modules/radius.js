// RADIUS 登录配置（社区版）：登录方式页的 RADIUS 页签，表单由这里渲染进 #radius-config

const RADIUS_MAX_SERVERS = 5;
const RADIUS_DEFAULT_PORT = 1812;
const RADIUS_TEXT_FIELDS = ['timeoutMs', 'retries', 'nasIdentifier', 'nasIpAddress'];
const RADIUS_BOOL_FIELDS = ['enabled', 'autoCreateUser', 'allowMissingMessageAuthenticator', 'skipPlatformTwoFactor'];

// 默认角色下拉框里含「全部权限 *」的角色代码，选中时提示、保存前确认
let radiusWildcardRoles = new Set();

function radiusForm() {
    return document.getElementById('radiusConfigForm');
}

function radiusCheckboxHtml(name, labelKey, hintKey, hintStyle) {
    const hint = hintKey
        ? `<small style="${hintStyle || 'color:#6b7280;'}"${name === 'allowMissingMessageAuthenticator' ? ' id="radiusMaWarning"' : ''}>${escapeHtml(t(hintKey))}</small>`
        : '';
    return `
        <div class="form-item">
            <label style="display:flex;align-items:center;gap:8px;"><input type="checkbox" name="${escapeHtml(name)}"> <span>${escapeHtml(t(labelKey))}</span></label>
            ${hint}
        </div>`;
}

/** 页签内容（只渲染一次；切换语言后重新进入页签时按当前语言重画） */
function renderRadiusPanel() {
    const panel = document.getElementById('radius-config');
    if (!panel) return;
    panel.innerHTML = `
        <h3>${escapeHtml(t('radius.tab'))}</h3>
        <p style="color:var(--text-3);margin:0 0 16px;font-size:13px;">${escapeHtml(t('radius.page.subtitle'))}</p>
        <form id="radiusConfigForm" class="config-form" autocomplete="off" style="max-width:760px;">
            ${radiusCheckboxHtml('enabled', 'radius.form.enabled', 'radius.form.localFirstHint')}
            <div class="form-item">
                <label>${escapeHtml(t('radius.form.servers'))}</label>
                <small style="color:#6b7280;display:block;margin-bottom:8px;">${escapeHtml(t('radius.form.serversHint'))}</small>
                <div class="radius-server-head" style="display:grid;grid-template-columns:28px 2fr 96px 2fr 64px;gap:8px;font-size:12px;color:var(--text-3);margin-bottom:4px;">
                    <span></span><span>${escapeHtml(t('radius.form.host'))}</span><span>${escapeHtml(t('radius.form.port'))}</span><span>${escapeHtml(t('radius.form.sharedSecret'))}</span><span></span>
                </div>
                <div id="radiusServerList"></div>
                <div><button type="button" class="btn-secondary btn-sm" id="radiusAddServer">${escapeHtml(t('radius.form.addServer'))}</button></div>
                <small style="color:#6b7280;display:block;margin-top:6px;">${escapeHtml(t('radius.form.secretHint'))}</small>
            </div>
            <div style="display:grid;grid-template-columns:repeat(4,1fr);gap:12px;">
                <div class="form-item"><label>${escapeHtml(t('radius.form.timeout'))}</label><input type="number" name="timeoutMs" min="2000" max="10000" placeholder="3000"></div>
                <div class="form-item"><label>${escapeHtml(t('radius.form.retries'))}</label><input type="number" name="retries" min="0" max="3" placeholder="1"></div>
                <div class="form-item"><label>${escapeHtml(t('radius.form.nasIdentifier'))}</label><input type="text" name="nasIdentifier" maxlength="64" placeholder="opsflow"></div>
                <div class="form-item"><label>${escapeHtml(t('radius.form.nasIpAddress'))}</label><input type="text" name="nasIpAddress" placeholder="10.0.0.8"></div>
            </div>
            <small style="color:#6b7280;display:block;margin:-6px 0 12px;">${escapeHtml(t('radius.form.timeoutHint'))}</small>
            <small id="radiusTimeoutRaised" style="color:#b45309;display:none;margin:-6px 0 12px;"></small>
            ${radiusCheckboxHtml('autoCreateUser', 'radius.form.autoCreateUser', 'radius.form.autoCreateUserHint')}
            <div class="form-item" style="max-width:360px;">
                <label>${escapeHtml(t('radius.form.defaultRole'))}</label>
                <select name="defaultRole" id="radiusDefaultRole"><option value="">${escapeHtml(t('radius.form.noRole'))}</option></select>
            </div>
            ${radiusCheckboxHtml('skipPlatformTwoFactor', 'radius.form.skipTwoFactor', 'radius.form.skipTwoFactorHint')}
            ${radiusCheckboxHtml('allowMissingMessageAuthenticator', 'radius.form.allowMissingMa', 'radius.form.allowMissingMaWarning', 'color:#dc2626;display:none;')}
            <p style="color:#6b7280;font-size:13px;margin:0 0 12px;">${escapeHtml(t('radius.form.otpHint'))}</p>
            <div class="form-item" style="border-top:1px solid #e5e7eb;padding-top:12px;">
                <label>${escapeHtml(t('radius.form.testHint'))}</label>
                <div style="display:grid;grid-template-columns:1fr 1fr;gap:12px;">
                    <input type="text" id="radiusTestUsername" placeholder="${escapeHtml(t('radius.form.testUsername'))}" autocomplete="off">
                    <input type="password" id="radiusTestPassword" placeholder="${escapeHtml(t('radius.form.testPassword'))}" autocomplete="new-password">
                </div>
            </div>
            <div id="radiusTestResult" style="display:none;margin:8px 0;padding:10px 12px;border-radius:6px;font-size:13px;"></div>
            <div style="display:flex;gap:10px;flex-wrap:wrap;">
                <button type="button" class="btn-secondary" id="radiusTestBtn">${escapeHtml(t('radius.action.test'))}</button>
                <button type="submit" class="btn-primary">${escapeHtml(t('radius.action.save'))}</button>
            </div>
        </form>`;
    const form = radiusForm();
    form.addEventListener('submit', saveRadiusConfig);
    document.getElementById('radiusAddServer').addEventListener('click', () => addRadiusServerRow());
    document.getElementById('radiusTestBtn').addEventListener('click', event => testRadiusConnection(event.currentTarget));
    form.elements.allowMissingMessageAuthenticator.addEventListener('change', syncRadiusMaWarning);
    document.getElementById('radiusServerList').addEventListener('click', event => {
        const remove = event.target.closest('.radius-server-remove');
        if (remove) {
            remove.closest('.radius-server-row').remove();
            syncRadiusServerRows();
        }
    });
}

function syncRadiusMaWarning() {
    const form = radiusForm();
    const warning = document.getElementById('radiusMaWarning');
    if (form && warning) {
        warning.style.display = form.elements.allowMissingMessageAuthenticator.checked ? 'block' : 'none';
    }
}

/** 加一行服务器；server 为已保存的（共享密钥只带 hasSharedSecret） */
function addRadiusServerRow(server) {
    const list = document.getElementById('radiusServerList');
    if (!list || list.querySelectorAll('.radius-server-row').length >= RADIUS_MAX_SERVERS) return;
    const s = server || {};
    const row = document.createElement('div');
    row.className = 'radius-server-row';
    row.style.cssText = 'display:grid;grid-template-columns:28px 2fr 96px 2fr 64px;gap:8px;align-items:center;margin-bottom:8px;';
    row.innerHTML = `
        <span class="radius-server-order" style="color:var(--text-3);font-size:13px;text-align:center;"></span>
        <input type="text" name="host" value="${escapeHtml(s.host || '')}" placeholder="${escapeHtml(t('radius.form.hostPlaceholder'))}">
        <input type="number" name="port" min="1" max="65535" value="${escapeHtml(String(s.port || RADIUS_DEFAULT_PORT))}">
        <input type="password" name="sharedSecret" autocomplete="new-password"
               placeholder="${escapeHtml(t(s.hasSharedSecret ? 'radius.form.secretSet' : 'radius.form.secretUnset'))}">
        <button type="button" class="btn-danger btn-sm radius-server-remove">${escapeHtml(t('radius.form.removeServer'))}</button>`;
    list.appendChild(row);
    syncRadiusServerRows();
}

/** 序号（尝试顺序）、空列表提示、「添加」按钮到上限禁用 */
function syncRadiusServerRows() {
    const list = document.getElementById('radiusServerList');
    if (!list) return;
    const rows = list.querySelectorAll('.radius-server-row');
    rows.forEach((row, i) => { row.querySelector('.radius-server-order').textContent = String(i + 1); });
    let empty = list.querySelector('.radius-server-empty');
    if (!rows.length && !empty) {
        empty = document.createElement('div');
        empty.className = 'radius-server-empty';
        empty.style.cssText = 'color:var(--text-4);font-size:13px;padding:6px 0;';
        empty.textContent = t('radius.form.noServers');
        list.appendChild(empty);
    } else if (rows.length && empty) {
        empty.remove();
    }
    const add = document.getElementById('radiusAddServer');
    if (add) add.disabled = rows.length >= RADIUS_MAX_SERVERS;
}

async function loadRadiusRoles(selected) {
    const select = document.getElementById('radiusDefaultRole');
    if (!select) return;
    radiusWildcardRoles = await fillRoleCodeSelect(select, selected, {
        emptyLabel: t('radius.form.noRole'),
        notGrantableTitle: t('radius.form.roleNotGrantable'),
        wildcardWarning: t('radius.form.wildcardRoleWarning')
    });
}

function fillRadiusForm(cfg) {
    const form = radiusForm();
    if (!form || !cfg) return;
    RADIUS_TEXT_FIELDS.forEach(name => {
        form.elements[name].value = cfg[name] != null ? cfg[name] : '';
    });
    RADIUS_BOOL_FIELDS.forEach(name => {
        form.elements[name].checked = cfg[name] === true || cfg[name] === 'true';
    });
    const raised = document.getElementById('radiusTimeoutRaised');
    if (raised) {
        const stored = Number(cfg.storedTimeoutMs);
        raised.textContent = cfg.storedTimeoutMs != null
            ? t('radius.form.timeoutRaised', { stored: String(stored), min: String(cfg.timeoutMs) }) : '';
        raised.style.display = cfg.storedTimeoutMs != null ? 'block' : 'none';
    }
    document.getElementById('radiusServerList').innerHTML = '';
    (Array.isArray(cfg.servers) ? cfg.servers : []).forEach(s => addRadiusServerRow(s));
    syncRadiusServerRows();
    syncRadiusMaWarning();
}

async function loadRadiusPage() {
    renderRadiusPanel();
    showRadiusResult(null);
    try {
        const resp = await fetch('/api/system/radius');
        const cfg = await resp.json().catch(() => ({}));
        if (!resp.ok) {
            notify(cfg.message || (t('radius.msg.loadFailed') + ' HTTP ' + resp.status));
            return;
        }
        fillRadiusForm(cfg);
        await loadRadiusRoles(cfg.defaultRole || '');
    } catch (e) {
        notify(t('radius.msg.loadFailed') + ': ' + (e.message || e));
    }
}

/** 表单 → 请求体：共享密钥只在填了新值时提交（留空表示沿用同一地址+端口已保存的） */
function collectRadiusForm() {
    const form = radiusForm();
    const body = {};
    RADIUS_TEXT_FIELDS.forEach(name => { body[name] = form.elements[name].value.trim(); });
    RADIUS_BOOL_FIELDS.forEach(name => { body[name] = form.elements[name].checked; });
    body.defaultRole = form.elements.defaultRole.value;
    body.servers = Array.from(document.querySelectorAll('#radiusServerList .radius-server-row')).map(row => {
        const server = { host: row.querySelector('[name="host"]').value.trim() };
        const port = row.querySelector('[name="port"]').value.trim();
        server.port = port === '' ? RADIUS_DEFAULT_PORT : Number(port);
        const secret = row.querySelector('[name="sharedSecret"]').value;
        if (secret) server.sharedSecret = secret;
        return server;
    });
    return body;
}

function showRadiusResult(result) {
    const box = document.getElementById('radiusTestResult');
    if (!box) return;
    box.textContent = '';
    if (!result) {
        box.style.display = 'none';
        return;
    }
    const ok = !!result.success;
    box.style.display = 'block';
    box.style.background = ok ? '#ecfdf5' : '#fef2f2';
    box.style.color = ok ? '#047857' : '#b91c1c';
    const head = document.createElement('div');
    head.textContent = (ok ? '✓ ' : '✗ ') + (result.message || (ok ? '' : t('radius.msg.testFailed')));
    box.appendChild(head);
    (Array.isArray(result.servers) ? result.servers : []).forEach(s => {
        const line = document.createElement('div');
        line.className = 'radius-test-line';
        line.style.cssText = 'margin-top:6px;color:' + (s.outcome === 'ACCEPT' ? '#047857' : '#b91c1c') + ';';
        const outcome = t('radius.outcome.' + s.outcome);
        line.textContent = `${s.server}：${outcome === 'radius.outcome.' + s.outcome ? s.outcome : outcome}`
            + `（${Number(s.elapsedMs) || 0} ms） ${s.message || ''}`;
        box.appendChild(line);
    });
}

// 测试连接、保存进行中时再点不重复发请求（runExclusive 见 utils.js）
function testRadiusConnection(button) {
    return runExclusive('radius-test', () => doTestRadiusConnection(), button);
}

async function doTestRadiusConnection() {
    const body = collectRadiusForm();
    const passwordInput = document.getElementById('radiusTestPassword');
    body.testUsername = (document.getElementById('radiusTestUsername').value || '').trim();
    body.testPassword = passwordInput.value || '';
    if (!body.testUsername || !body.testPassword) {
        showRadiusResult({ success: false, message: t('radius.msg.testNeedAccount') });
        return;
    }
    showRadiusResult({ success: true, message: t('radius.msg.testing') });
    try {
        const resp = await fetch('/api/system/radius/test', {
            method: 'POST',
            headers: { 'Content-Type': 'application/json' },
            body: JSON.stringify(body)
        });
        const data = await resp.json().catch(() => ({}));
        if (!resp.ok) {
            showRadiusResult({ success: false, message: data.message || (t('radius.msg.testFailed') + ' HTTP ' + resp.status) });
            return;
        }
        showRadiusResult(data);
    } catch (e) {
        showRadiusResult({ success: false, message: t('radius.msg.testFailed') + ': ' + (e.message || e) });
    } finally {
        passwordInput.value = '';
    }
}

function saveRadiusConfig(event) {
    // 阻止表单默认提交放在锁外面：被忽略的重复提交也不能真的提交表单
    if (event) event.preventDefault();
    return runExclusive('radius-save', () => doSaveRadiusConfig(), event && event.submitter);
}

async function doSaveRadiusConfig() {
    const form = radiusForm();
    if (form.elements.enabled.checked && form.elements.allowMissingMessageAuthenticator.checked
        && !await confirmDialog(t('radius.msg.allowMissingMaConfirm'))) {
        return;
    }
    if (radiusWildcardRoles.has(form.elements.defaultRole.value) && !await confirmDialog(t('radius.msg.wildcardRoleConfirm'))) {
        return;
    }
    try {
        const resp = await fetch('/api/system/radius', {
            method: 'PUT',
            headers: { 'Content-Type': 'application/json' },
            body: JSON.stringify(collectRadiusForm())
        });
        const data = await resp.json().catch(() => ({}));
        if (!resp.ok) {
            notify(data.message || (t('common.saveFailed') + ' HTTP ' + resp.status));
            return;
        }
        fillRadiusForm(data);
        await loadRadiusRoles(data.defaultRole || '');
        notify(t('radius.msg.saved'));
    } catch (e) {
        notify((t('common.saveFailed') + ': ') + (e.message || e));
    }
}

window.loadRadiusPage = loadRadiusPage;
window.saveRadiusConfig = saveRadiusConfig;
window.testRadiusConnection = testRadiusConnection;
// 登录方式页的 RADIUS 页签：切到该页签时加载配置
if (typeof registerConfigTabLoader === 'function') {
    registerConfigTabLoader('radius', loadRadiusPage);
}
