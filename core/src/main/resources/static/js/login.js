// 登录功能（含 i18n + 企业品牌）
(function initLoginI18n() {
    if (typeof applyI18n === 'function') {
        applyI18n(document);
    }
})();

// 登录页扩展（如企业版的品牌、扫码登录）：按 /api/ui/login-extensions 合并文案、按顺序加载脚本；
// 单个扩展失败只影响它自己，登录表单不受影响。扩展加载完（成功或失败）后渲染外部登录入口，按钮文案用得上扩展的文案包
(async function loadLoginExtensions() {
    try {
        await loadLoginExtensionScripts();
    } finally {
        renderLoginEntries();
    }
})();

async function loadLoginExtensionScripts() {
    let manifest;
    try {
        const resp = await fetch('/api/ui/login-extensions');
        if (!resp.ok) return;
        manifest = await resp.json();
    } catch (e) {
        console.warn('Load login extensions failed', e);
        return;
    }
    const i18n = window.OpsFlowI18n;
    for (const ext of (manifest && manifest.extensions) || []) {
        try {
            for (const url of ext.messageBundles || []) {
                const resp = await fetch(url);
                if (!resp.ok) throw new Error(url + ' HTTP ' + resp.status);
                const bundle = await resp.json();
                Object.keys(bundle || {}).forEach(locale => {
                    if (!i18n || !i18n.messages) return;
                    const target = i18n.messages[locale] || (i18n.messages[locale] = {});
                    Object.keys(bundle[locale] || {}).forEach(key => {
                        if (!Object.prototype.hasOwnProperty.call(target, key)) target[key] = bundle[locale][key];
                    });
                });
            }
            for (const url of ext.scripts || []) {
                await new Promise((resolve, reject) => {
                    const el = document.createElement('script');
                    el.src = url;
                    el.onload = resolve;
                    el.onerror = () => reject(new Error(url + ' 加载失败')); // i18n-ignore
                    document.body.appendChild(el);
                });
            }
        } catch (e) {
            console.error('[login-ext] 扩展 ' + ext.id + ' 加载失败', e); // i18n-ignore
        }
    }
    if (typeof applyI18n === 'function') {
        applyI18n(document);
    }
}

// ---- 外部登录入口（OIDC 身份源，以及扩展提供的单点登录）：按 GET /api/auth/login-entries 的顺序，
// 在登录按钮下方插入「或」分隔线和竖排通栏按钮；列表为空或接口出错时什么都不插，登录页保持原样。
// 按钮用同一个中性图标加文字（不用各家商标和品牌色）：label 是管理员填的显示名，按纯文本显示；labelKey 按多语言文案显示。
// 只接受站内的 /api/auth/<方式>/login 或 /api/auth/<方式>/<标识>/login，防止返回值被篡改成外部链接。
// 扩展可按 data-sso-provider 给按钮挂点击处理（如扫码登录，用事件委托，不依赖渲染先后）。
const LOGIN_ENTRY_URL = /^\/api\/auth\/[a-z]+(\/[a-z0-9-]+)?\/login$/;

async function renderLoginEntries() {
    let entries;
    try {
        const response = await fetch('/api/auth/login-entries');
        if (!response.ok) return;
        entries = await response.json();
    } catch (e) {
        console.warn('Load login entries failed', e);
        return;
    }
    const usable = (Array.isArray(entries) ? entries : []).filter(e => e && typeof e.loginUrl === 'string'
        && LOGIN_ENTRY_URL.test(e.loginUrl) && (typeof e.label === 'string' || typeof e.labelKey === 'string'));
    const form = document.getElementById('loginForm');
    if (!form) return;
    const old = document.getElementById('ssoLoginBox');
    if (old) old.remove();
    if (!usable.length) return;

    const box = document.createElement('div');
    box.id = 'ssoLoginBox';
    box.className = 'sso-login-box';

    const divider = document.createElement('div');
    divider.className = 'sso-divider';
    const dividerText = document.createElement('span');
    dividerText.setAttribute('data-i18n', 'login.or');
    dividerText.textContent = t('login.or');
    divider.appendChild(dividerText);
    box.appendChild(divider);

    const list = document.createElement('div');
    list.className = 'sso-login-list';
    usable.forEach(entry => {
        const a = document.createElement('a');
        a.className = 'btn-sso-login';
        a.href = entry.loginUrl;
        a.setAttribute('data-sso-provider', String(entry.id || ''));
        a.appendChild(loginEntryIcon());
        const label = document.createElement('span');
        if (typeof entry.label === 'string') {
            label.textContent = entry.label;
        } else {
            label.setAttribute('data-i18n', entry.labelKey);
            label.textContent = t(entry.labelKey);
        }
        a.appendChild(label);
        list.appendChild(a);
    });
    box.appendChild(list);
    // 插在表单末尾（登录按钮下方）
    form.appendChild(box);
}
window.renderLoginEntries = renderLoginEntries;

/** 16px 线性「进入」图标（门框加箭头），所有外部登录按钮共用 */
function loginEntryIcon() {
    const ns = 'http://www.w3.org/2000/svg';
    const svg = document.createElementNS(ns, 'svg');
    svg.setAttribute('viewBox', '0 0 24 24');
    svg.setAttribute('width', '16');
    svg.setAttribute('height', '16');
    svg.setAttribute('fill', 'none');
    svg.setAttribute('stroke', 'currentColor');
    svg.setAttribute('stroke-width', '1.8');
    svg.setAttribute('stroke-linecap', 'round');
    svg.setAttribute('stroke-linejoin', 'round');
    svg.setAttribute('aria-hidden', 'true');
    ['M15 3h4a2 2 0 0 1 2 2v14a2 2 0 0 1-2 2h-4', 'M10 17l5-5-5-5', 'M15 12H3'].forEach(d => {
        const path = document.createElementNS(ns, 'path');
        path.setAttribute('d', d);
        svg.appendChild(path);
    });
    return svg;
}

// ---- 登录页提示：#errorMsg、#twoFactorError 共用。tone 取 danger / warning / info，文字一律 textContent。
// danger / warning 用 role="alert"（读屏立即播报），info 只是告知，用 role="status" + aria-live="polite"
const LOGIN_NOTICE_TONES = ['danger', 'warning', 'info'];

function showLoginNotice(el, message, tone) {
    if (!el) {
        return;
    }
    clearLoginNotice(el);
    if (!message) {
        return;
    }
    const kind = LOGIN_NOTICE_TONES.indexOf(tone) >= 0 ? tone : 'danger';
    el.classList.add('login-notice', 'is-' + kind);
    if (kind === 'info') {
        el.setAttribute('role', 'status');
        el.setAttribute('aria-live', 'polite');
    } else {
        el.setAttribute('role', 'alert');
        el.removeAttribute('aria-live');
    }
    el.textContent = message;
}

function clearLoginNotice(el) {
    if (!el) {
        return;
    }
    el.textContent = '';
    LOGIN_NOTICE_TONES.forEach(function(kind) { el.classList.remove('is-' + kind); });
}

/** 登录失败按后端 code 选颜色：锁定是「等一会儿再试」，用 warning；其余（含旧后端不带 code）都是 danger */
function loginFailureTone(code) {
    return code === 'locked' ? 'warning' : 'danger';
}

// 用户名或密码错误时两个输入框标红（aria-invalid），用户改任一个就一起去掉
const LOGIN_CREDENTIAL_FIELDS = ['username', 'password'];

function markLoginFieldsInvalid(invalid) {
    LOGIN_CREDENTIAL_FIELDS.forEach(function(id) {
        const input = document.getElementById(id);
        if (!input) return;
        if (invalid) {
            input.setAttribute('aria-invalid', 'true');
        } else {
            input.removeAttribute('aria-invalid');
        }
    });
}

LOGIN_CREDENTIAL_FIELDS.forEach(function(id) {
    const input = document.getElementById(id);
    if (input) {
        input.addEventListener('input', function() { markLoginFieldsInvalid(false); });
    }
});

/** 提交中按钮显示 busyKey 的文案；结束时恢复按钮自己的 data-i18n 文案（期间切过语言也对） */
function setLoginButtonBusy(button, busy, busyKey) {
    if (!button) {
        return;
    }
    button.disabled = busy;
    if (busy) {
        button.setAttribute('aria-busy', 'true');
        button.textContent = t(busyKey);
    } else {
        button.removeAttribute('aria-busy');
        const key = button.getAttribute('data-i18n');
        if (key) {
            button.textContent = t(key);
        }
    }
}

document.getElementById('loginForm').addEventListener('submit', async function(e) {
    e.preventDefault();
    // 登录请求进行中时忽略再次提交（连点「登录」、连按回车），请求结束后恢复按钮
    const submit = this.querySelector('button[type="submit"], .btn-login');
    if (submit && submit.disabled) {
        return;
    }

    const username = document.getElementById('username').value;
    const password = document.getElementById('password').value;
    const errorMsg = document.getElementById('errorMsg');

    clearLoginNotice(errorMsg);
    markLoginFieldsInvalid(false);
    setLoginButtonBusy(submit, true, 'login.submitting');

    try {
        const response = await fetch('/api/auth/login', {
            method: 'POST',
            headers: {
                'Content-Type': 'application/json'
            },
            body: JSON.stringify({ username, password })
        });

        const data = await response.json();

        if (data.success) {
            finishLogin(data);
        } else if (data.step === 'two_factor') {
            showTwoFactorStep(data.username || username);
        } else {
            showLoginNotice(errorMsg, data.message || t('login.failed'), loginFailureTone(data.code));
            if (data.code === 'bad_credentials') {
                markLoginFieldsInvalid(true);
                const passwordInput = document.getElementById('password');
                passwordInput.value = '';
                passwordInput.focus();
            }
        }
    } catch (error) {
        showLoginNotice(errorMsg, t('login.retry'), 'danger');
        console.error('Login error:', error);
    } finally {
        setLoginButtonBusy(submit, false);
    }
});

// 已登录时打开登录页（书签、浏览器后退等）：直接回到控制台，有 next 去 next。
// 强制改密、强制绑定两步验证由控制台弹窗处理，这里不区分。
// 单点登录回来的两步验证、单点登录报错、会话过期跳回时不检查（要留在登录页；过期时检查也必然失败）。
// 放在下面几个读地址栏参数的函数之前：它们会把参数从地址栏去掉。
(function redirectIfSignedIn() {
    const params = new URLSearchParams(window.location.search);
    if (params.has('two_factor') || params.has('sso_error') || params.get('reason') === 'expired') {
        return;
    }
    fetch('/api/auth/user')
        .then(function(response) { return response.ok ? response.json() : null; })
        .then(function(user) {
            if (user && user.authenticated === true) {
                replaceLocation(loginRedirectTarget());
            }
        })
        .catch(function() { /* 接口不通就留在登录页 */ });
})();

/** 换掉当前地址（不留在浏览器历史里，后退不会再回到登录页） */
function replaceLocation(url) {
    window.location.replace(url);
}

(function showSsoErrorFromQuery() {
    const params = new URLSearchParams(window.location.search);
    const err = params.get('sso_error');
    if (!err) {
        return;
    }
    showLoginNotice(document.getElementById('errorMsg'), err, 'danger');
    const url = new URL(window.location.href);
    url.searchParams.delete('sso_error');
    window.history.replaceState({}, '', url.pathname + (url.search || '') + url.hash);
})();

// 控制台里会话过期（接口返回 401）跳回来时带 reason=expired：提示一次，地址栏去掉 reason，next 保留
(function showSessionExpiredFromQuery() {
    const url = new URL(window.location.href);
    if (url.searchParams.get('reason') !== 'expired') {
        return;
    }
    showLoginNotice(document.getElementById('errorMsg'), t('login.sessionExpired'), 'info');
    url.searchParams.delete('reason');
    window.history.replaceState({}, '', url.pathname + (url.search || '') + url.hash);
})();

// 单点登录确认身份后，账号还要动态码时服务端跳回 /index.html?two_factor=1：取待验证的用户名，直接显示第二步
(function resumeTwoFactorFromQuery() {
    const url = new URL(window.location.href);
    if (url.searchParams.get('two_factor') !== '1') {
        return;
    }
    url.searchParams.delete('two_factor');
    window.history.replaceState({}, '', url.pathname + (url.search || '') + url.hash);
    fetch('/api/auth/two-factor/pending')
        .then(function(response) { return response.json(); })
        .then(function(data) {
            if (data && data.success && data.username) {
                showTwoFactorStep(data.username);
                return;
            }
            showLoginNotice(document.getElementById('errorMsg'), t('twoFactor.err.pendingExpired'), 'info');
        })
        .catch(function(error) {
            showLoginNotice(document.getElementById('errorMsg'), t('login.retry'), 'danger');
            console.error('Two-factor pending error:', error);
        });
})();

/** 登录后回到哪里：next 参数只接受站内相对路径（以单个 / 开头），否则去首页 */
function loginRedirectTarget() {
    try {
        const next = new URLSearchParams(window.location.search).get('next');
        // 浏览器解析地址时会去掉制表符、换行，「/<Tab>/evil.com」会变成「//evil.com」，所以带空白或控制字符的一律不认
        if (next && /^\/(?![\/\\])/.test(next) && !/[\s\u0000-\u001f\u007f]/.test(next) && !/^\/index\.html/.test(next)) {
            return next;
        }
    } catch (e) {
        /* 忽略非法参数 */
    }
    return '/statistics';
}

function finishLogin(data) {
    if (data.token) {
        localStorage.setItem('token', data.token);
    }
    window.location.href = loginRedirectTarget();
}

// ---- 登录第二步（两步验证）：在同一个登录框里原位切换，提交到 /api/auth/two-factor/verify
const twoFactorStep = { username: '', useRecovery: false };

function showTwoFactorStep(username) {
    twoFactorStep.username = username;
    twoFactorStep.useRecovery = false;
    document.getElementById('loginForm').hidden = true;
    document.getElementById('twoFactorForm').hidden = false;
    clearLoginNotice(document.getElementById('twoFactorError'));
    renderTwoFactorMode();
}

function renderTwoFactorMode() {
    const recovery = twoFactorStep.useRecovery;
    const input = document.getElementById('twoFactorCode');
    const label = document.getElementById('twoFactorCodeLabel');
    const toggle = document.getElementById('twoFactorToggle');
    updateTwoFactorHint();
    label.setAttribute('data-i18n', recovery ? 'login.twoFactor.recoveryLabel' : 'login.twoFactor.codeLabel');
    label.textContent = t(recovery ? 'login.twoFactor.recoveryLabel' : 'login.twoFactor.codeLabel');
    toggle.setAttribute('data-i18n', recovery ? 'login.twoFactor.useCode' : 'login.twoFactor.useRecovery');
    toggle.textContent = t(recovery ? 'login.twoFactor.useCode' : 'login.twoFactor.useRecovery');
    input.value = '';
    input.classList.toggle('totp-code-input', !recovery);
    input.classList.toggle('recovery-code-input', recovery);
    if (recovery) {
        input.removeAttribute('inputmode');
        input.removeAttribute('pattern');
        input.setAttribute('maxlength', '20');
        input.setAttribute('autocomplete', 'off');
        input.setAttribute('placeholder', 'xxxx-xxxx');
    } else {
        input.setAttribute('inputmode', 'numeric');
        input.setAttribute('pattern', '[0-9]*');
        input.setAttribute('maxlength', '6');
        input.setAttribute('autocomplete', 'one-time-code');
        input.removeAttribute('placeholder');
    }
    input.focus();
}

async function backToPasswordStep(message, tone) {
    // 作废服务端的待验证状态（会话里只有它），再回到账号密码表单
    try {
        await fetch('/api/auth/logout', { method: 'POST' });
    } catch (e) {
        // 忽略：待验证状态 5 分钟后自然失效
    }
    document.getElementById('twoFactorForm').hidden = true;
    document.getElementById('loginForm').hidden = false;
    const password = document.getElementById('password');
    password.value = '';
    showLoginNotice(document.getElementById('errorMsg'), message || '', tone);
    password.focus();
}

function twoFactorErrorText(data) {
    const n = data.remainingAttempts;
    switch (data.code) {
        case 'two_factor.code_invalid':
            return n == null ? t('login.twoFactor.empty') : t('twoFactor.err.codeInvalid', { n: n });
        case 'two_factor.recovery_invalid':
            return t('twoFactor.err.recoveryInvalid', { n: n == null ? '-' : n });
        default:
            return data.message || t('login.failed');
    }
}

document.getElementById('twoFactorForm').addEventListener('submit', async function(e) {
    e.preventDefault();
    const input = document.getElementById('twoFactorCode');
    const errorEl = document.getElementById('twoFactorError');
    const submit = document.getElementById('twoFactorSubmit');
    const value = input.value.trim();
    clearLoginNotice(errorEl);
    if (!value) {
        showLoginNotice(errorEl, t(twoFactorStep.useRecovery ? 'login.twoFactor.emptyRecovery' : 'login.twoFactor.empty'), 'danger');
        input.focus();
        return;
    }
    const body = twoFactorStep.useRecovery ? { recoveryCode: value } : { code: value.replace(/\s+/g, '') };
    submit.disabled = true;
    try {
        const response = await fetch('/api/auth/two-factor/verify', {
            method: 'POST',
            headers: { 'Content-Type': 'application/json' },
            body: JSON.stringify(body)
        });
        const data = await response.json();
        if (data.success) {
            finishLogin(data);
            return;
        }
        if (data.code === 'two_factor.too_many') {
            backToPasswordStep(t('twoFactor.err.tooMany'));
        } else if (data.code === 'two_factor.expired') {
            // 只是超时，不算出错
            backToPasswordStep(t('twoFactor.err.expired'), 'info');
        } else if (!data.code) {
            // 账号已被锁定等：待验证状态已作废，回到账号密码表单显示后端提示
            backToPasswordStep(data.message || t('login.failed'));
        } else {
            showLoginNotice(errorEl, twoFactorErrorText(data), 'danger');
            input.select();
        }
    } catch (error) {
        showLoginNotice(errorEl, t('login.retry'), 'danger');
        console.error('Two-factor verify error:', error);
    } finally {
        submit.disabled = false;
    }
});

document.getElementById('twoFactorToggle').addEventListener('click', function() {
    twoFactorStep.useRecovery = !twoFactorStep.useRecovery;
    clearLoginNotice(document.getElementById('twoFactorError'));
    renderTwoFactorMode();
});

document.getElementById('twoFactorBack').addEventListener('click', function() {
    backToPasswordStep('');
});

function updateTwoFactorHint() {
    document.getElementById('twoFactorHint').textContent = twoFactorStep.useRecovery
        ? t('login.twoFactor.recoveryHint')
        : t('login.twoFactor.hint', { username: twoFactorStep.username });
}

// 社区版源码入口：只在版本接口明确返回社区版时显示
let loginVersionInfo = null;
(async function loadLoginSourceNotice() {
    if (!window.OpsFlowSourceNotice) {
        return;
    }
    loginVersionInfo = await OpsFlowSourceNotice.fetchVersionInfo();
    OpsFlowSourceNotice.render(document.getElementById('loginSourceNotice'), loginVersionInfo);
})();

// 切换语言时 applyI18n 只刷新 data-i18n 元素；带账号名的提示、源码入口单独重写
window.onLocaleChange = function() {
    if (!document.getElementById('twoFactorForm').hidden) {
        updateTwoFactorHint();
    }
    if (window.OpsFlowSourceNotice) {
        OpsFlowSourceNotice.render(document.getElementById('loginSourceNotice'), loginVersionInfo);
    }
    // 和控制台一致：扩展（如企业品牌）监听此事件，在 applyI18n 重置文案后重新应用
    try {
        window.dispatchEvent(new CustomEvent('opsflow:localechange'));
    } catch (e) {
        console.warn('localechange event failed', e);
    }
};
