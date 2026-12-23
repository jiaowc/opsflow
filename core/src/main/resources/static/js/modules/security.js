// ============================================
// 安全设置页：两步验证策略（页签 two-factor）
// 策略存在系统配置 security.twoFactorPolicy（off / required），统计来自 /api/security/two-factor/summary
// 「用户自愿开启」（optional）已取消、不能再选，但老环境存着的照旧生效，接口仍会返回它
// ============================================

const SECURITY_POLICIES = ['off', 'required'];
const SECURITY_LEGACY_POLICY = 'optional';
let securityLoadedPolicy = null;
let securitySummary = null;

/** 回显已保存的策略；是已取消的 optional 时一个都不选中，并在选项上方提示改选 */
function renderSecurityPolicy(policy) {
    const legacy = policy === SECURITY_LEGACY_POLICY;
    securityLoadedPolicy = legacy || SECURITY_POLICIES.includes(policy) ? policy : 'off';
    document.querySelectorAll('#securityTwoFactorForm input[name="twoFactorPolicy"]').forEach(input => {
        input.checked = input.value === securityLoadedPolicy;
    });
    const notice = document.getElementById('securityTwoFactorLegacyNotice');
    if (!notice) return;
    // 空的 .login-notice 不显示；带 data-i18n 的文字切换语言时会跟着换
    if (legacy) {
        notice.setAttribute('data-i18n', 'security.policy.legacyOptional');
        notice.textContent = t('security.policy.legacyOptional');
    } else {
        notice.removeAttribute('data-i18n');
        notice.textContent = '';
    }
}

/** 当前登录的管理员适用两步验证、但还没绑定 */
function securitySelfNotEnrolled() {
    const tf = currentUser && currentUser.twoFactor;
    return !!(tf && tf.eligible && !tf.enrolled);
}

/** 「全员强制」保存后马上请管理员自己绑定，免得退出后绑不上、进不来；可以关掉，页面照常能改回「关闭」 */
function promptSecuritySelfEnroll() {
    openTwoFactorModal(false, enrolled => {
        if (enrolled) {
            loadSecurityTwoFactorTab();
        } else {
            notify(t('security.policy.selfNotEnrolled'), 'warning');
        }
    });
}

async function loadSecurityTwoFactorTab() {
    const summaryEl = document.getElementById('securityTwoFactorSummary');
    const form = document.getElementById('securityTwoFactorForm');
    if (!form) return;
    try {
        const resp = await fetch('/api/security/two-factor/summary');
        if (!resp.ok) throw new Error('HTTP ' + resp.status);
        securitySummary = await resp.json();
    } catch (e) {
        console.error('Load two-factor summary error:', e);
        securitySummary = null;
        if (summaryEl) summaryEl.textContent = t('security.twoFactor.summaryFailed');
        return;
    }
    renderSecurityPolicy(securitySummary.policy);
    if (summaryEl) {
        summaryEl.textContent = t('security.twoFactor.summary', {
            enrolled: Number(securitySummary.enrolled) || 0,
            total: Number(securitySummary.eligible) || 0
        });
    }
}
window.loadSecurityTwoFactorTab = loadSecurityTwoFactorTab;

async function saveSecurityTwoFactor(event) {
    if (event) event.preventDefault();
    const form = document.getElementById('securityTwoFactorForm');
    const checked = form && form.querySelector('input[name="twoFactorPolicy"]:checked');
    if (!checked) {
        notify(t('security.policy.chooseFirst'), 'warning');
        return;
    }
    const policy = checked.value;
    if (policy === securityLoadedPolicy) {
        notify(t('security.policy.unchanged'), 'info');
        return;
    }
    await runExclusive('security-two-factor', () => submitSecurityPolicy(policy));
}
window.saveSecurityTwoFactor = saveSecurityTwoFactor;

async function submitSecurityPolicy(policy) {
    let selfNotEnrolled = false;
    if (policy === 'required') {
        // 页面打开后自己的绑定可能被重置过，先取最新状态
        await tfRefreshCurrentUser();
        selfNotEnrolled = securitySelfNotEnrolled();
        const total = securitySummary ? Number(securitySummary.eligible) || 0 : 0;
        const enrolled = securitySummary ? Number(securitySummary.enrolled) || 0 : 0;
        const key = selfNotEnrolled ? 'security.policy.confirmRequiredSelf' : 'security.policy.confirmRequired';
        if (!await confirmDialog(t(key, { n: Math.max(total - enrolled, 0) }))) return;
    } else if (policy === 'off') {
        if (!await confirmDialog(t('security.policy.confirmOff'))) return;
    }
    const btn = document.getElementById('securityTwoFactorSaveBtn');
    if (btn) btn.disabled = true;
    try {
        const resp = await fetch('/api/system/config/batch', {
            method: 'POST',
            headers: { 'Content-Type': 'application/json' },
            body: JSON.stringify({ configType: 'security', values: { twoFactorPolicy: policy } })
        });
        if (!resp.ok) {
            const data = await resp.json().catch(() => ({}));
            notify(t('common.saveFailed') + ': ' + (data.message || data.error || resp.status), 'error');
            return;
        }
        notify(t('security.policy.saved'), 'success');
        renderSecurityPolicy(policy);
        if (currentUser && currentUser.twoFactor) {
            currentUser.twoFactor.policy = policy;
            if (typeof updateTwoFactorMenuItem === 'function') updateTwoFactorMenuItem();
        }
        if (selfNotEnrolled) promptSecuritySelfEnroll();
        await loadSecurityTwoFactorTab();
    } catch (e) {
        notify(t('common.saveFailed') + ': ' + (e.message || e), 'error');
    } finally {
        if (btn) btn.disabled = false;
    }
}

if (typeof registerConfigTabLoader === 'function') {
    registerConfigTabLoader('two-factor', loadSecurityTwoFactorTab);
}
