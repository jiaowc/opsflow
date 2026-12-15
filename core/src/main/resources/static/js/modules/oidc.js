// 「登录方式 → OIDC」页签（社区版）：OIDC 身份源列表、添加 / 编辑弹窗、测试连接、删除。
// 接口：GET/POST /api/system/login-providers、PUT/DELETE /api/system/login-providers/{id}、POST /api/system/login-providers/test

const OIDC_TEXT_FIELDS = ['name', 'code', 'issuer', 'clientId', 'redirectUri', 'clientAuthMethod', 'scopes',
    'usernameClaim', 'nameClaim', 'emailClaim', 'autoCreateRole', 'postLogoutRedirectUri',
    'authorizationEndpoint', 'tokenEndpoint', 'jwksUri', 'userinfoEndpoint', 'endSessionEndpoint'];
const OIDC_BOOL_FIELDS = ['enabled', 'autoCreateUser', 'linkByEmail', 'rpLogout', 'discovery', 'useUserInfo',
    'allowHs256', 'skipTlsVerify'];

/** 列表里最近一次加载的身份源（编辑时按 id 取） */
let oidcProviders = [];
/** 弹窗里正在编辑的身份源 id，新建时为 null */
let oidcEditingId = null;

async function loadOidcProviders() {
    const list = document.getElementById('oidcProviderList');
    if (!list) return;
    list.innerHTML = '<tr><td colspan="6" class="oidc-empty">' + escapeHtml(t('oidc.loading')) + '</td></tr>';
    try {
        const resp = await fetch('/api/system/login-providers');
        const data = await resp.json().catch(() => []);
        if (!resp.ok) {
            throw new Error((data && data.message) || ('HTTP ' + resp.status));
        }
        oidcProviders = Array.isArray(data) ? data : [];
        renderOidcProviders();
    } catch (e) {
        list.innerHTML = '<tr><td colspan="6" class="oidc-empty is-error">'
            + escapeHtml(t('oidc.msg.loadFailed') + ': ' + (e.message || e)) + '</td></tr>';
    }
}
window.loadOidcProviders = loadOidcProviders;

function renderOidcProviders() {
    const list = document.getElementById('oidcProviderList');
    if (!list) return;
    if (!oidcProviders.length) {
        list.innerHTML = '<tr><td colspan="6" class="oidc-empty">' + escapeHtml(t('oidc.empty')) + '</td></tr>';
        return;
    }
    list.innerHTML = oidcProviders.map(p => {
        const status = !p.enabled
            ? `<span class="oidc-status is-off">${escapeHtml(t('oidc.status.disabled'))}</span>`
            : (p.ready === false
                ? `<span class="oidc-status is-warn">${escapeHtml(t('oidc.status.incomplete'))}</span>`
                : `<span class="oidc-status is-on">${escapeHtml(t('oidc.status.enabled'))}</span>`);
        const id = Number(p.id);
        return `
        <tr data-provider-id="${id}">
            <td class="oidc-name-cell">${escapeHtml(p.name || '')}</td>
            <td><code>${escapeHtml(p.code || '')}</code></td>
            <td class="oidc-issuer-cell" title="${escapeHtml(p.issuer || '')}">${p.issuer ? escapeHtml(p.issuer) : '<span class="oidc-muted">-</span>'}</td>
            <td>${status}</td>
            <td>${escapeHtml(t(p.autoCreateUser ? 'oidc.autoCreate.on' : 'oidc.autoCreate.off'))}</td>
            <td>${renderRowActions(`<button type="button" class="btn-edit" onclick="showOidcProviderModal(${id})">${escapeHtml(t('common.modify'))}</button>`,
                [{ label: t('common.delete'), fn: 'deleteOidcProvider', args: [id], tone: 'danger' }])}</td>
        </tr>`;
    }).join('');
}

/** 回调地址的建议值：当前浏览器访问的地址 + /api/auth/oidc/<标识>/callback */
function oidcSuggestedRedirect(code) {
    return code ? window.location.origin + '/api/auth/oidc/' + code + '/callback' : '';
}

function oidcFormHtml(p, isEdit) {
    const v = name => escapeHtml(p && p[name] != null ? String(p[name]) : '');
    const checked = (name, dflt) => ((p && p[name] != null ? p[name] === true : dflt) ? ' checked' : '');
    const authMethod = (p && p.clientAuthMethod) || 'client_secret_basic';
    const secretPlaceholder = isEdit ? t(p.hasClientSecret ? 'oidc.form.secretSet' : 'oidc.form.secretUnset') : '';
    const check = (name, key, dflt, hintKey, hintClass) => `
            <div class="form-item">
                <label class="oidc-check"><input type="checkbox" name="${/* html-safe: 字段名是代码里的常量 */ name}"${/* html-safe: 只会是空串或 checked */ checked(name, dflt)}> <span>${escapeHtml(t(key))}</span></label>
                ${hintKey ? `<small class="${hintClass || ''}">${escapeHtml(t(hintKey))}</small>` : ''}
            </div>`;
    const text = (name, key, opts) => {
        const o = opts || {};
        return `
            <div class="form-item${/* html-safe: 样式类是代码里的常量 */ o.cls ? ' ' + o.cls : ''}">
                <label>${escapeHtml(t(key))}${o.required ? REQUIRED_MARK : ''}</label>
                <input type="${/* html-safe: 代码里的常量 */ o.type || 'text'}" name="${/* html-safe: 字段名是代码里的常量 */ name}" value="${/* html-safe: v() 已转义 */ o.noValue ? '' : v(name)}"${o.required ? ' required' : ''}${o.readOnly ? ' readonly' : ''}${o.placeholder ? ` placeholder="${escapeHtml(o.placeholder)}"` : ''}${o.autocomplete ? ` autocomplete="${o.autocomplete}"` : ''}>
                ${o.hint ? `<small>${escapeHtml(t(o.hint))}</small>` : ''}
            </div>`;
    };
    return `
        <form id="oidcProviderForm" class="oidc-provider-form" autocomplete="off">
            <section class="oidc-section">
                <h4 class="oidc-section-title">${escapeHtml(t('oidc.section.basic'))}</h4>
                ${/* html-safe: 表单项由 text() 生成，内部已转义 */ text('name', 'oidc.form.name', { required: true, placeholder: t('oidc.form.namePlaceholder'), cls: 'field-md' })}
                ${/* html-safe: 表单项由 text() 生成，内部已转义 */ text('code', 'oidc.form.code', { required: true, readOnly: isEdit, placeholder: t('oidc.form.codePlaceholder'), hint: 'oidc.form.codeHint', cls: 'field-md' })}
                ${/* html-safe: 表单项由 check() 生成，内部已转义 */ check('enabled', 'oidc.form.enabled', false, 'oidc.form.enabledHint')}
                ${/* html-safe: 表单项由 text() 生成，内部已转义 */ text('sortOrder', 'oidc.form.sortOrder', { type: 'number', hint: 'oidc.form.sortOrderHint', cls: 'field-xs' })}
            </section>
            <section class="oidc-section">
                <h4 class="oidc-section-title">${escapeHtml(t('oidc.section.idp'))}</h4>
                ${/* html-safe: 表单项由 text() 生成，内部已转义 */ text('issuer', 'oidc.form.issuer', { placeholder: t('oidc.form.issuerPlaceholder'), hint: 'oidc.form.issuerHint' })}
                ${/* html-safe: 表单项由 text() 生成，内部已转义 */ text('clientId', 'oidc.form.clientId', { cls: 'field-md' })}
                <div class="form-item field-md">
                    <label>${escapeHtml(t('oidc.form.clientSecret'))}</label>
                    <input type="password" name="clientSecret" value="" autocomplete="new-password"${secretPlaceholder ? ` placeholder="${escapeHtml(secretPlaceholder)}"` : ''}>
                    ${isEdit && p.hasClientSecret ? `<label class="oidc-check oidc-clear-secret"><input type="checkbox" name="clearClientSecret"> <span>${escapeHtml(t('oidc.form.clearSecret'))}</span></label>` : ''}
                </div>
                ${/* html-safe: 表单项由 text() 生成，内部已转义 */ text('redirectUri', 'oidc.form.redirectUri', { hint: 'oidc.form.redirectUriHint' })}
                <div class="form-item field-sm">
                    <label>${escapeHtml(t('oidc.form.clientAuthMethod'))}</label>
                    <select name="clientAuthMethod">
                        <option value="client_secret_basic"${authMethod === 'client_secret_basic' ? ' selected' : ''}>client_secret_basic</option>
                        <option value="client_secret_post"${authMethod === 'client_secret_post' ? ' selected' : ''}>client_secret_post</option>
                    </select>
                </div>
                ${/* html-safe: 表单项由 text() 生成，内部已转义 */ text('scopes', 'oidc.form.scopes', { placeholder: 'openid profile email', hint: 'oidc.form.scopesHint', cls: 'field-md' })}
            </section>
            <section class="oidc-section">
                <h4 class="oidc-section-title">${escapeHtml(t('oidc.section.account'))}</h4>
                <div class="oidc-claim-row">
                    ${/* html-safe: 表单项由 text() 生成，内部已转义 */ text('usernameClaim', 'oidc.form.usernameClaim', { placeholder: 'preferred_username' })}
                    ${/* html-safe: 表单项由 text() 生成，内部已转义 */ text('nameClaim', 'oidc.form.nameClaim', { placeholder: 'name' })}
                    ${/* html-safe: 表单项由 text() 生成，内部已转义 */ text('emailClaim', 'oidc.form.emailClaim', { placeholder: 'email' })}
                </div>
                <small class="oidc-claim-hint">${escapeHtml(t('oidc.form.claimHint'))}</small>
                ${/* html-safe: 表单项由 check() 生成，内部已转义 */ check('autoCreateUser', 'oidc.form.autoCreateUser', false, 'oidc.form.autoCreateUserHint')}
                <div class="form-item field-md">
                    <label>${escapeHtml(t('oidc.form.autoCreateRole'))}</label>
                    <select name="autoCreateRole" id="oidcDefaultRole"></select>
                </div>
                ${/* html-safe: 表单项由 check() 生成，内部已转义 */ check('linkByEmail', 'oidc.form.linkByEmail', false, 'oidc.form.linkByEmailHint')}
            </section>
            <section class="oidc-section">
                <h4 class="oidc-section-title">${escapeHtml(t('oidc.section.logout'))}</h4>
                ${/* html-safe: 表单项由 check() 生成，内部已转义 */ check('rpLogout', 'oidc.form.rpLogout', false, 'oidc.form.rpLogoutHint')}
                ${/* html-safe: 表单项由 text() 生成，内部已转义 */ text('postLogoutRedirectUri', 'oidc.form.postLogoutRedirectUri', { placeholder: window.location.origin + '/index.html', hint: 'oidc.form.postLogoutRedirectUriHint' })}
            </section>
            <details class="oidc-section oidc-advanced"${p && (p.discovery === false || p.useUserInfo || p.allowHs256 || p.skipTlsVerify) ? ' open' : ''}>
                <summary class="oidc-section-title">${escapeHtml(t('oidc.section.advanced'))}</summary>
                ${/* html-safe: 表单项由 check() 生成，内部已转义 */ check('discovery', 'oidc.form.discovery', true, 'oidc.form.discoveryHint')}
                ${/* html-safe: 表单项由 text() 生成，内部已转义 */ text('authorizationEndpoint', 'oidc.form.authorizationEndpoint')}
                ${/* html-safe: 表单项由 text() 生成，内部已转义 */ text('tokenEndpoint', 'oidc.form.tokenEndpoint')}
                ${/* html-safe: 表单项由 text() 生成，内部已转义 */ text('jwksUri', 'oidc.form.jwksUri')}
                ${/* html-safe: 表单项由 text() 生成，内部已转义 */ text('userinfoEndpoint', 'oidc.form.userinfoEndpoint')}
                ${/* html-safe: 表单项由 text() 生成，内部已转义 */ text('endSessionEndpoint', 'oidc.form.endSessionEndpoint')}
                ${/* html-safe: 表单项由 check() 生成，内部已转义 */ check('useUserInfo', 'oidc.form.useUserInfo', false, 'oidc.form.useUserInfoHint')}
                ${/* html-safe: 表单项由 check() 生成，内部已转义 */ check('allowHs256', 'oidc.form.allowHs256', false, 'oidc.form.allowHs256Hint')}
                ${/* html-safe: 表单项由 check() 生成，内部已转义 */ check('skipTlsVerify', 'oidc.form.skipTlsVerify', false, 'oidc.form.skipTlsWarning', 'oidc-danger-hint')}
            </details>
            <div class="oidc-test-bar">
                <button type="button" class="btn-secondary" id="oidcTestButton" onclick="testOidcProvider()">${escapeHtml(t('oidc.action.test'))}</button>
                <div id="oidcTestResult" class="oidc-test-result" role="status" hidden></div>
            </div>
        </form>`;
}

/** 打开添加（不传 id）或编辑弹窗 */
async function showOidcProviderModal(id) {
    const isEdit = id != null;
    const p = isEdit ? oidcProviders.find(x => Number(x.id) === Number(id)) : null;
    if (isEdit && !p) return;
    oidcEditingId = isEdit ? Number(id) : null;
    showModal(escapeHtml(t(isEdit ? 'oidc.form.editTitle' : 'oidc.form.createTitle')), oidcFormHtml(p, isEdit),
        () => saveOidcProvider(), { size: 'lg' });
    const form = document.getElementById('oidcProviderForm');
    if (!form) return;
    if (!isEdit) {
        // 新建：回调地址跟着标识建议，用户手改过就不再覆盖
        const code = form.elements.code;
        const redirect = form.elements.redirectUri;
        let touched = false;
        redirect.addEventListener('input', () => { touched = true; });
        code.addEventListener('input', () => {
            if (!touched) redirect.value = oidcSuggestedRedirect(code.value.trim());
        });
    }
    await fillRoleCodeSelect(form.elements.autoCreateRole, isEdit ? (p.autoCreateRole || '') : 'VIEWER', {
        emptyLabel: t('oidc.form.noRole'),
        notGrantableTitle: t('oidc.form.roleNotGrantable'),
        wildcardWarning: t('oidc.form.wildcardRoleWarning')
    });
}
window.showOidcProviderModal = showOidcProviderModal;

function collectOidcForm() {
    const form = document.getElementById('oidcProviderForm');
    const data = {};
    OIDC_TEXT_FIELDS.forEach(name => {
        if (form.elements[name]) data[name] = form.elements[name].value.trim();
    });
    OIDC_BOOL_FIELDS.forEach(name => {
        if (form.elements[name]) data[name] = form.elements[name].checked;
    });
    const order = form.elements.sortOrder.value.trim();
    data.sortOrder = order === '' ? 0 : Number(order);
    data.clientSecret = form.elements.clientSecret.value;
    if (form.elements.clearClientSecret) data.clearClientSecret = form.elements.clearClientSecret.checked;
    if (oidcEditingId != null) delete data.code;
    return data;
}

async function saveOidcProvider() {
    const form = document.getElementById('oidcProviderForm');
    if (!form || !form.reportValidity()) return;
    const data = collectOidcForm();
    const role = form.elements.autoCreateRole;
    if (data.enabled && data.skipTlsVerify && !await confirmDialog(t('oidc.msg.insecureConfirm'))) return;
    if (data.autoCreateUser && role && (role._roleWildcardCodes || new Set()).has(role.value)
        && !await confirmDialog(t('oidc.msg.wildcardRoleConfirm'))) return;
    const isEdit = oidcEditingId != null;
    try {
        const resp = await fetch('/api/system/login-providers' + (isEdit ? '/' + oidcEditingId : ''), {
            method: isEdit ? 'PUT' : 'POST',
            headers: { 'Content-Type': 'application/json' },
            body: JSON.stringify(data)
        });
        const result = await resp.json().catch(() => ({}));
        if (!resp.ok) {
            notify(result.message || (t('common.saveFailed') + ' HTTP ' + resp.status));
            return;
        }
        closeModal();
        notify(t('oidc.msg.saved'), 'success');
        await loadOidcProviders();
    } catch (e) {
        notify(t('common.saveFailed') + ': ' + (e.message || e));
    }
}

/** 用弹窗里的值测试（编辑时带 id，Client Secret 留空用已保存的），不保存 */
function testOidcProvider() {
    return runExclusive('oidc-test', () => doTestOidcProvider(), document.getElementById('oidcTestButton'));
}
window.testOidcProvider = testOidcProvider;

async function doTestOidcProvider() {
    const box = document.getElementById('oidcTestResult');
    if (!box) return;
    const data = collectOidcForm();
    if (oidcEditingId != null) data.id = oidcEditingId;
    box.hidden = false;
    box.className = 'oidc-test-result';
    box.textContent = t('oidc.action.testing');
    try {
        const resp = await fetch('/api/system/login-providers/test', {
            method: 'POST',
            headers: { 'Content-Type': 'application/json' },
            body: JSON.stringify(data)
        });
        const result = await resp.json().catch(() => ({}));
        const ok = resp.ok && result.success === true;
        box.className = 'oidc-test-result ' + (ok ? 'is-ok' : 'is-error');
        box.textContent = t(ok ? 'oidc.test.ok' : 'oidc.test.failed') + '：' + (result.message || ('HTTP ' + resp.status));
    } catch (e) {
        box.className = 'oidc-test-result is-error';
        box.textContent = t('oidc.test.failed') + '：' + (e.message || e);
    }
}

async function deleteOidcProvider(id) {
    const p = oidcProviders.find(x => Number(x.id) === Number(id));
    if (!p) return;
    if (!await confirmDialog(t('oidc.msg.deleteConfirm', { name: p.name || p.code }), { tone: 'danger' })) return;
    try {
        const resp = await fetch('/api/system/login-providers/' + Number(id), { method: 'DELETE' });
        const result = await resp.json().catch(() => ({}));
        if (!resp.ok) {
            notify(result.message || (t('common.deleteFailed') + ' HTTP ' + resp.status));
            return;
        }
        notify(t('oidc.msg.deleted'), 'success');
        await loadOidcProviders();
    } catch (e) {
        notify(t('common.deleteFailed') + ': ' + (e.message || e));
    }
}
window.deleteOidcProvider = deleteOidcProvider;

// 登录方式页的 OIDC 页签：切到该页签时加载列表
if (typeof registerConfigTabLoader === 'function') {
    registerConfigTabLoader('oidc', loadOidcProviders);
}
