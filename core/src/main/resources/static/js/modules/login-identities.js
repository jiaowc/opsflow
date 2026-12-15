// 右上角用户菜单「登录方式」（社区版）：查看、自助绑定、解绑外部登录方式（目前是 OIDC 身份源）。
// 接口：GET /api/auth/identities、POST /api/auth/identities/{provider}/bind（{password}）、DELETE /api/auth/identities/{provider}
// 绑定：先输当前密码，通过后整页跳到身份提供方登录，回来后跳到 /statistics?identity_bind=<结果>，由 handleIdentityBindResult 提示。

/** 弹窗里的列表：[{provider, label 或 labelKey, bound}] */
let loginIdentities = [];

/** 整页跳转（测试里换成记录函数） */
window.loginIdentitiesNavigate = url => { window.location.assign(url); };

function loginIdentityLabel(item) {
    return typeof item.label === 'string' ? item.label : (item.labelKey ? t(item.labelKey) : String(item.provider || ''));
}

async function fetchLoginIdentities() {
    const resp = await fetch('/api/auth/identities');
    const data = await resp.json().catch(() => []);
    if (!resp.ok) {
        throw new Error((data && data.message) || ('HTTP ' + resp.status));
    }
    return Array.isArray(data) ? data : [];
}

/** 有可自助绑定的登录方式时才显示菜单项 */
async function refreshLoginIdentitiesMenuItem() {
    const item = document.getElementById('loginIdentitiesMenuItem');
    if (!item) return;
    try {
        loginIdentities = await fetchLoginIdentities();
    } catch (e) {
        loginIdentities = [];
    }
    item.hidden = loginIdentities.length === 0;
}
window.refreshLoginIdentitiesMenuItem = refreshLoginIdentitiesMenuItem;

async function openLoginIdentitiesModal() {
    const menu = document.getElementById('userMenu');
    if (menu) menu.classList.remove('open');
    showModal(escapeHtml(t('identities.title')),
        `<p class="login-identity-intro">${escapeHtml(t('identities.intro'))}</p>
         <div id="loginIdentityList" class="login-identity-list" aria-live="polite">${escapeHtml(t('identities.loading'))}</div>`,
        null, { size: 'md' });
    try {
        loginIdentities = await fetchLoginIdentities();
        renderLoginIdentities();
    } catch (e) {
        const list = document.getElementById('loginIdentityList');
        if (list) list.textContent = t('identities.loadFailed') + ': ' + (e.message || e);
    }
}
window.openLoginIdentitiesModal = openLoginIdentitiesModal;

function renderLoginIdentities() {
    const list = document.getElementById('loginIdentityList');
    if (!list) return;
    list.innerHTML = loginIdentities.map(item => {
        const provider = escapeHtml(String(item.provider || ''));
        const bound = item.bound === true;
        return `
        <div class="login-identity-row" data-provider="${provider}">
            <div class="login-identity-main">
                <span class="login-identity-name">${escapeHtml(loginIdentityLabel(item))}</span>
                <span class="login-identity-state ${bound ? 'is-bound' : 'is-unbound'}">${escapeHtml(t(bound ? 'identities.bound' : 'identities.unbound'))}</span>
                ${bound
                    ? `<button type="button" class="btn-secondary btn-sm" data-action="unbind">${escapeHtml(t('identities.action.unbind'))}</button>`
                    : `<button type="button" class="btn-primary btn-sm" data-action="bind">${escapeHtml(t('identities.action.bind'))}</button>`}
            </div>
            <div class="login-identity-bind" hidden></div>
        </div>`;
    }).join('');
    list.querySelectorAll('.login-identity-row').forEach(row => {
        const provider = row.getAttribute('data-provider');
        const button = row.querySelector('button[data-action]');
        button.addEventListener('click', () => {
            if (button.getAttribute('data-action') === 'bind') {
                showLoginIdentityBindForm(provider);
            } else {
                unbindLoginIdentity(provider);
            }
        });
    });
}

function loginIdentityRow(provider) {
    return Array.from(document.querySelectorAll('.login-identity-row'))
        .find(r => r.getAttribute('data-provider') === provider) || null;
}

/** 展开「当前密码」输入框（同一时间只展开一个） */
function showLoginIdentityBindForm(provider) {
    document.querySelectorAll('.login-identity-bind').forEach(el => { el.hidden = true; el.innerHTML = ''; });
    const row = loginIdentityRow(provider);
    if (!row) return;
    const box = row.querySelector('.login-identity-bind');
    const inputId = 'loginIdentityPassword';
    box.innerHTML = `
        <label for="${inputId}">${escapeHtml(t('identities.passwordLabel'))}</label>
        <div class="login-identity-bind-line">
            <input type="password" id="${inputId}" autocomplete="current-password">
            <button type="button" class="btn-primary btn-sm" data-bind-submit>${escapeHtml(t('identities.action.continue'))}</button>
            <button type="button" class="btn-secondary btn-sm" data-bind-cancel>${escapeHtml(t('identities.action.cancel'))}</button>
        </div>
        <small>${escapeHtml(t('identities.passwordHint'))}</small>
        <div class="login-identity-error" role="alert"></div>`;
    box.hidden = false;
    const input = box.querySelector('input');
    box.querySelector('[data-bind-submit]').addEventListener('click', () => submitLoginIdentityBind(provider));
    box.querySelector('[data-bind-cancel]').addEventListener('click', () => { box.hidden = true; box.innerHTML = ''; });
    input.addEventListener('keydown', e => {
        if (e.key === 'Enter') {
            e.preventDefault();
            submitLoginIdentityBind(provider);
        }
    });
    input.focus();
}

/** 提交当前密码，成功后整页跳到身份提供方 */
function submitLoginIdentityBind(provider) {
    const row = loginIdentityRow(provider);
    const button = row && row.querySelector('[data-bind-submit]');
    return runExclusive('identity-bind', () => doSubmitLoginIdentityBind(provider), button);
}
window.submitLoginIdentityBind = submitLoginIdentityBind;

async function doSubmitLoginIdentityBind(provider) {
    const row = loginIdentityRow(provider);
    if (!row) return;
    const input = row.querySelector('input[type=password]');
    const error = row.querySelector('.login-identity-error');
    const password = input ? input.value : '';
    if (!password) {
        if (error) error.textContent = t('identities.passwordRequired');
        if (input) input.focus();
        return;
    }
    if (error) error.textContent = '';
    try {
        const resp = await fetch('/api/auth/identities/' + encodeURIComponent(provider) + '/bind', {
            method: 'POST',
            headers: { 'Content-Type': 'application/json' },
            body: JSON.stringify({ password })
        });
        const data = await resp.json().catch(() => ({}));
        if (!resp.ok || !data.success || typeof data.redirect !== 'string' || !data.redirect.startsWith('/api/auth/')) {
            if (error) error.textContent = data.message || ('HTTP ' + resp.status);
            return;
        }
        window.loginIdentitiesNavigate(data.redirect);
    } catch (e) {
        if (error) error.textContent = e.message || String(e);
    }
}

async function unbindLoginIdentity(provider) {
    const item = loginIdentities.find(x => x.provider === provider);
    if (!item) return;
    if (!await confirmDialog(t('identities.unbindConfirm', { name: loginIdentityLabel(item) }), { tone: 'danger' })) return;
    try {
        const resp = await fetch('/api/auth/identities/' + encodeURIComponent(provider), { method: 'DELETE' });
        const data = await resp.json().catch(() => ({}));
        if (!resp.ok) {
            notify(data.message || ('HTTP ' + resp.status));
            return;
        }
        notify(t('identities.unbound.done'), 'success');
        loginIdentities = await fetchLoginIdentities();
        renderLoginIdentities();
    } catch (e) {
        notify(e.message || String(e));
    }
}
window.unbindLoginIdentity = unbindLoginIdentity;

const IDENTITY_BIND_RESULTS = {
    bound: { key: 'identities.result.bound', type: 'success' },
    taken: { key: 'identities.result.taken', type: 'error' },
    expired: { key: 'identities.result.expired', type: 'error' },
    no_intent: { key: 'identities.result.no_intent', type: 'error' }
};

/** 绑定回来（/statistics?identity_bind=结果）时按结果提示，并从地址栏去掉这个参数 */
function handleIdentityBindResult(search) {
    const value = new URLSearchParams(search || '').get('identity_bind');
    const result = value && IDENTITY_BIND_RESULTS[value];
    if (!result) return;
    notify(t(result.key), result.type);
    try {
        const url = new URL(window.location.href);
        if (url.searchParams.has('identity_bind')) {
            url.searchParams.delete('identity_bind');
            window.history.replaceState(window.history.state, '', url.pathname + url.search + url.hash);
        }
    } catch (e) {
        // 地址栏处理失败不影响提示
    }
}
window.handleIdentityBindResult = handleIdentityBindResult;
