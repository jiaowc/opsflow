// ============================================
// 工具函数模块 - API调用、数据处理、下拉框加载等
// ============================================

/**
 * 必填星号，拼在 <label> 文字后面：<label>${escapeHtml(标签文字)}${REQUIRED_MARK}</label>。
 * 写死的 HTML（html-safe）；星号对读屏隐藏，必填由输入框的 required / aria-required 表达。
 * 星号、required 和 JS 校验三者要一致，检查见 scripts/dev/check-required-mark.js。
 */
const REQUIRED_MARK = '<span class="required-mark" aria-hidden="true">*</span>';

// 加载环境列表（用于下拉框）
async function loadEnvs() {
    try {
        const response = await fetch('/api/env/list');
        if (response.ok) {
            mockEnvs = await response.json() || [];
        }
    } catch (error) {
        console.error('Load envs error:', error);
    }
    
    // 填充环境下拉框
    const envSelect = document.getElementById('envId');
    if (envSelect) {
        envSelect.innerHTML = `<option value="">${escapeHtml(t('common.selectEnv'))}</option>`;
        mockEnvs.forEach(env => {
            const option = document.createElement('option');
            option.value = env.id;
            option.textContent = env.name;
            envSelect.appendChild(option);
        });
    }
}

// 加载服务列表（用于下拉框）
async function loadServicesForSelect() {
    try {
        const response = await fetch('/api/service/list');
        if (response.ok) {
            mockServices = await response.json() || [];
        }
    } catch (error) {
        console.error('Load services error:', error);
    }
    
    const serviceSelect = document.getElementById('serviceId');
    if (serviceSelect) {
        serviceSelect.innerHTML = `<option value="">${escapeHtml(t('common.selectService'))}</option>`;
        mockServices.forEach(service => {
            const option = document.createElement('option');
            option.value = service.id;
            // 显示服务代码（GitLab项目名称），如果没有则显示服务名称
            option.textContent = service.code || service.name;
            serviceSelect.appendChild(option);
        });
    }
}

// 获取服务列表（用于构建任务等，仅使用后端真实数据）
async function getServicesList() {
    try {
        const response = await fetch('/api/service/list');
        if (response.ok) {
            const services = await response.json();
            return Array.isArray(services) ? services : [];
        }
    } catch (error) {
        console.error('Load services error:', error);
    }
    return [];
}

// 加载构建节点（用于下拉框）
async function loadNodesForSelect() {
    try {
        const response = await fetch('/api/node/list');
        if (response.ok) {
            mockNodes = await response.json() || [];
        }
    } catch (error) {
        console.error('Load nodes error:', error);
    }
}

// 刷新全局节点列表（用于Pipeline等）
async function refreshGlobalNodes() {
    try {
        const response = await fetch('/api/node/list');
        if (response.ok) {
            const nodes = await response.json();
            mockNodes = nodes || [];
            return mockNodes;
        }
    } catch (error) {
        console.error('Load nodes error:', error);
    }
    return mockNodes || [];
}

// API调用封装 - GET请求
async function apiGet(url) {
    try {
        const response = await fetch(url);
        if (response.ok) {
            return await response.json();
        }
        return null;
    } catch (error) {
        console.error('API GET error:', error);
        return null;
    }
}

// API调用封装 - POST请求
async function apiPost(url, data) {
    try {
        const response = await fetch(url, {
            method: 'POST',
            headers: { 'Content-Type': 'application/json' },
            body: JSON.stringify(data)
        });
        return response;
    } catch (error) {
        console.error('API POST error:', error);
        throw error;
    }
}

// API调用封装 - PUT请求
async function apiPut(url, data) {
    try {
        const response = await fetch(url, {
            method: 'PUT',
            headers: { 'Content-Type': 'application/json' },
            body: JSON.stringify(data)
        });
        return response;
    } catch (error) {
        console.error('API PUT error:', error);
        throw error;
    }
}

// API调用封装 - DELETE请求
async function apiDelete(url) {
    try {
        const response = await fetch(url, { method: 'DELETE' });
        return response;
    } catch (error) {
        console.error('API DELETE error:', error);
        throw error;
    }
}

// 处理API错误响应
async function handleApiError(response) {
    let errorMessage = t('common.unknownError');
    try {
        const errorText = await response.text();
        if (errorText) {
            try {
                const error = JSON.parse(errorText);
                errorMessage = error.message || error.error || errorText;
            } catch (e) {
                errorMessage = errorText;
            }
        }
    } catch (e) {
        errorMessage = 'HTTP ' + response.status + ': ' + response.statusText;
    }
    return errorMessage;
}

// 格式化日期
/**
 * HTML 转义：所有拼进 innerHTML / 模板字符串的后端数据都必须经过它。
 * 同时转义单引号，放进属性值或内联事件的字符串参数里也安全。
 * 全站只保留这一个实现，模块里不要再各写一份。
 */
function escapeHtml(text) {
    if (text == null) return '';
    return String(text)
        .replace(/&/g, '&amp;')
        .replace(/</g, '&lt;')
        .replace(/>/g, '&gt;')
        .replace(/"/g, '&quot;')
        .replace(/'/g, '&#39;');
}

/**
 * 全站统一的时间格式：YYYY-MM-DD HH:mm:ss（24 小时制、带秒，中英文相同，与后端 Jackson 的输出一致）；
 * options.dateOnly 为 true 时只显示 YYYY-MM-DD。返回纯文本，拼进 HTML 前要转义。
 * - 没带时区的字符串（后端的 yyyy-MM-dd HH:mm:ss、LocalDateTime 的 ISO 格式，可带毫秒）按字面数字显示，不做时区换算；
 * - 带时区（Z、+08:00）的字符串、时间戳、Date 对象按浏览器本地时间显示；
 * - 空值返回「-」；解析不了的值原样返回，不显示 Invalid Date。
 */
const DATE_TIME_PLAIN = /^(\d{4})-(\d{2})-(\d{2})(?:[ T](\d{2}):(\d{2})(?::(\d{2})(?:\.\d+)?)?)?$/;

function formatDateTime(value, options) {
    if (value === null || value === undefined || value === '') return '-';
    const dateOnly = !!(options && options.dateOnly);
    const pad = n => String(n).padStart(2, '0');
    const join = (y, mo, d, h, mi, s) => (dateOnly || h === undefined)
        ? `${y}-${pad(mo)}-${pad(d)}`
        : `${y}-${pad(mo)}-${pad(d)} ${pad(h)}:${pad(mi)}:${pad(s || 0)}`;
    const plain = typeof value === 'string' ? DATE_TIME_PLAIN.exec(value.trim()) : null;
    if (plain) {
        const [, y, mo, d, h, mi, s] = plain.map(v => (v === undefined ? undefined : Number(v)));
        // 按字面数字核对一遍，2026-13-45 这类非法日期原样返回
        const check = new Date(y, mo - 1, d, h || 0, mi || 0, s || 0);
        if (check.getFullYear() !== y || check.getMonth() !== mo - 1 || check.getDate() !== d
            || (h !== undefined && (check.getHours() !== h || check.getMinutes() !== mi))) {
            return String(value);
        }
        return join(y, mo, d, h, mi, s);
    }
    const date = value instanceof Date ? value : new Date(value);
    if (isNaN(date.getTime())) return String(value);
    return join(date.getFullYear(), date.getMonth() + 1, date.getDate(), date.getHours(), date.getMinutes(), date.getSeconds());
}

/** 旧名称，保留给已有调用；格式同 formatDateTime */
function formatDate(dateString) {
    return formatDateTime(dateString);
}

/**
 * 用户的显示名：「姓名 (用户名)」，半角括号、前面一个空格；没有姓名时只显示用户名。返回纯文本，拼进 HTML 前要转义。
 * 后端同样的规则见 com.opsflow.common.util.UserDisplayName，两边要一起改。
 */
function formatUserDisplay(realName, username) {
    const name = String(realName || '').trim();
    const user = String(username || '');
    return name ? `${name} (${user})` : user;
}

/**
 * 横向滚动的内容放不下时，在右侧加渐隐提示（class has-more-end，样式见 style.css），滚到最右时去掉。
 * root 里匹配 OVERFLOW_HINT_SELECTOR 的元素都会处理；可重复调用（同一元素只绑一次滚动监听），
 * 列表渲染或原地更新后调用一次即可，窗口尺寸变化时自动重新判断。
 */
const OVERFLOW_HINT_SELECTOR = '.pipeline-mini-stages, .pipeline-flow';

function updateOverflowHint(el) {
    const more = el.scrollWidth - el.clientWidth - el.scrollLeft > 1;
    el.classList.toggle('has-more-end', more);
}

function bindOverflowHints(root) {
    const scope = root || document;
    if (!scope.querySelectorAll) return;
    scope.querySelectorAll(OVERFLOW_HINT_SELECTOR).forEach(el => {
        if (!el.dataset.overflowHintBound) {
            el.dataset.overflowHintBound = 'true';
            el.addEventListener('scroll', () => updateOverflowHint(el), { passive: true });
        }
        updateOverflowHint(el);
    });
}

let overflowHintResizeTimer = null;
window.addEventListener('resize', () => {
    clearTimeout(overflowHintResizeTimer);
    overflowHintResizeTimer = setTimeout(() => bindOverflowHints(document), 150);
});

/** 构建、阶段的状态枚举（SUCCESS、FAILED、BUILDING 等）转成当前语言的文字；未知值原样返回。返回纯文本，拼进 HTML 时要转义 */
const BUILD_STATUS_KEYS = {
    SUCCESS: 'success', SUCCESSFUL: 'success',
    FAILED: 'failed', FAILURE: 'failed',
    BUILDING: 'building',
    DEPLOYING: 'deploying',
    RUNNING: 'running', IN_PROGRESS: 'running',
    PENDING: 'pending', QUEUED: 'pending',
    CREATED: 'created',
    ABORTED: 'aborted', CANCELLED: 'aborted', CANCELED: 'aborted',
    SKIPPED: 'skipped', NOT_EXECUTED: 'skipped'
};

function formatBuildStatus(status) {
    const key = BUILD_STATUS_KEYS[String(status || '').toUpperCase()];
    return key ? t('common.buildStatus.' + key) : String(status == null ? '' : status);
}

// 格式化状态显示
function formatStatus(status) {
    if (status === 1 || status === '1' || status === true) {
        return `<span class="status-tag is-on">${escapeHtml(t('common.enabled'))}</span>`;
    }
    return `<span class="status-tag is-off">${escapeHtml(t('common.disabled'))}</span>`;
}

// 防抖函数
/**
 * 页面重新可见（切回标签页、窗口恢复）时回调。
 * 轮询的回调里统一用 document.hidden 跳过不可见期间的请求，再用这个函数在切回来时立刻补刷一次，
 * 不用等下一个周期。
 */
function onPageVisible(callback) {
    document.addEventListener('visibilitychange', () => {
        if (!document.hidden) {
            try {
                callback();
            } catch (e) {
                console.warn('onPageVisible callback failed', e);
            }
        }
    });
}

function debounce(func, wait) {
    let timeout;
    return function executedFunction(...args) {
        const later = () => {
            clearTimeout(timeout);
            func(...args);
        };
        clearTimeout(timeout);
        timeout = setTimeout(later, wait);
    };
}

// 节流函数
function throttle(func, limit) {
    let inThrottle;
    return function(...args) {
        if (!inThrottle) {
            func.apply(this, args);
            inThrottle = true;
            setTimeout(() => inThrottle = false, limit);
        }
    };
}

// 进行中的操作（runExclusive 的 key），防重复提交用
const runExclusivePending = new Set();

/**
 * 防重复提交：同一个 key 的操作还没结束时，再次调用直接忽略（返回 undefined）。
 * key 带上业务前缀和 id，例如 'deploy-task:12'，这样列表刷新、按钮重画之后也挡得住。
 * button 可选：执行期间禁用并标 aria-busy="true"，结束后恢复原来的 disabled（按钮已被移出页面则不管）。
 * @param {string} key
 * @param {() => any} fn 可以是异步函数
 * @param {HTMLElement} [button]
 */
async function runExclusive(key, fn, button) {
    if (runExclusivePending.has(key)) return undefined;
    runExclusivePending.add(key);
    const wasDisabled = button ? button.disabled : false;
    if (button) {
        button.disabled = true;
        button.setAttribute('aria-busy', 'true');
    }
    try {
        return await fn();
    } finally {
        runExclusivePending.delete(key);
        if (button && button.isConnected) {
            button.disabled = wasDisabled;
            button.removeAttribute('aria-busy');
        }
    }
}

/**
 * 复制文字到剪贴板，失败时抛错（提示由调用方给）。
 * 用 http 地址打开时浏览器不给 navigator.clipboard，改用临时文本框复制。
 */
async function copyToClipboard(text) {
    if (navigator.clipboard && window.isSecureContext) {
        await navigator.clipboard.writeText(text);
        return;
    }
    const ta = document.createElement('textarea');
    ta.value = text;
    ta.setAttribute('readonly', '');
    ta.style.position = 'fixed';
    ta.style.opacity = '0';
    document.body.appendChild(ta);
    ta.select();
    const ok = document.execCommand('copy');
    document.body.removeChild(ta);
    if (!ok) throw new Error('execCommand copy failed');
}

/**
 * 表格里只放一行提示（暂无数据、加载中、加载失败），替换掉原有的行。
 * text 按纯文字显示（不当 HTML），调用方不用再转义；tone 为 'error' 时用错误样式。
 * @param {HTMLElement} tbody
 * @param {number} colspan 表格的列数
 * @param {string} text
 * @param {'error'} [tone]
 */
function renderTableMessage(tbody, colspan, text, tone) {
    if (!tbody) return;
    const tr = document.createElement('tr');
    tr.className = 'table-message-row';
    const td = document.createElement('td');
    td.colSpan = colspan;
    td.className = 'table-message' + (tone === 'error' ? ' is-error' : '');
    td.textContent = text == null ? '' : String(text);
    tr.appendChild(td);
    tbody.replaceChildren(tr);
}

/**
 * 列表接口失败（403、500、网络异常）时显示「加载失败：原因」，不要落到「暂无数据」的空状态。
 * 原因用 handleApiError(response) 或 error.message 取；401 已由 core.js 统一跳登录页，这里不用管。
 */
function renderListLoadFailed(tbody, colspan, reason) {
    renderTableMessage(tbody, colspan, t('common.loadFailedWith', { reason: reason || t('common.unknownError') }), 'error');
}

// 表单字段级校验：把出错字段所在的 .form-item 标红（红框 + 字段下方的原因），并滚动到它、聚焦。
// 用户改了这一项（input / change）就自动去掉标记；重新校验前用 clearFieldInvalid 清掉整张表单的旧标记。
// el 是要聚焦的控件（input / select / textarea）；没有 .form-item 包着时只设 aria-invalid。
function markFieldInvalid(el, message) {
    if (!el) return;
    const item = el.closest('.form-item');
    el.setAttribute('aria-invalid', 'true');
    if (item) {
        item.classList.add('is-invalid');
        let hint = item.querySelector(':scope > .field-error');
        if (!hint) {
            hint = document.createElement('div');
            hint.className = 'field-error';
        }
        // 提示紧跟在控件（或包着控件的那一层）后面，排在字段说明 small 前面
        let anchor = el;
        while (anchor.parentElement && anchor.parentElement !== item) anchor = anchor.parentElement;
        anchor.after(hint);
        hint.textContent = message == null ? '' : String(message);
        if (!item.dataset.invalidWatch) {
            item.dataset.invalidWatch = '1';
            const clear = () => clearFieldInvalidItem(item);
            item.addEventListener('input', clear);
            item.addEventListener('change', clear);
        }
    }
    if (typeof el.scrollIntoView === 'function') el.scrollIntoView({ block: 'nearest' });
    if (typeof el.focus === 'function') el.focus();
}

function clearFieldInvalidItem(item) {
    if (!item || !item.classList.contains('is-invalid')) return;
    item.classList.remove('is-invalid');
    item.querySelectorAll('[aria-invalid="true"]').forEach(c => c.removeAttribute('aria-invalid'));
    const hint = item.querySelector(':scope > .field-error');
    if (hint) hint.remove();
}

// 清掉 root（表单或弹窗）里所有字段级错误标记
function clearFieldInvalid(root) {
    if (!root) return;
    root.querySelectorAll('.form-item.is-invalid').forEach(clearFieldInvalidItem);
    root.querySelectorAll('[aria-invalid="true"]').forEach(c => c.removeAttribute('aria-invalid'));
}

/** 副本数（模版变量 ${replicas}）的上限，和后端 common/util/Replicas.MAX 一致；下限 0 */
const REPLICAS_MAX = 100;

/**
 * 读副本数输入框（环境默认副本数、流水线任务副本数、上线任务每个模块的副本数共用）：
 * 留空返回 null（不设置 / 跟随下一级）；0 ~ 100 的整数返回数字；否则把这一项标红并返回 undefined。
 */
function readReplicasInput(input) {
    if (!input) return null;
    const raw = String(input.value || '').trim();
    // type=number 里输入了非数字时 value 是空串，靠 badInput 认出来
    const bad = input.validity && input.validity.badInput;
    if (!raw && !bad) return null;
    if (bad || !/^\d+$/.test(raw) || Number(raw) > REPLICAS_MAX) {
        markFieldInvalid(input, t('common.replicasInvalid'));
        return undefined;
    }
    return Number(raw);
}

// 公共分页：每页条数下拉。onChangeFnName 是代码里写死的全局函数名，参数为选中的条数
function renderPageSizeSelect(currentSize, onChangeFnName, options = [10, 20, 50]) {
    return `
        <label style="font-size:13px;color:#6b7280;display:inline-flex;align-items:center;gap:6px;">
            ${escapeHtml(t('common.pager.perPageBefore'))}
            <select onchange="${/* html-safe: 代码里写死的函数名 */ onChangeFnName}(parseInt(this.value, 10))" style="padding:4px 8px;">
                ${options.map(n => `
                    <option value="${Number(n)}" ${Number(n) === Number(currentSize) ? 'selected' : ''}>${Number(n)}</option>
                `).join('')}
            </select>
            ${escapeHtml(t('common.pager.perPageAfter'))}
        </label>
    `;
}

// 公共分页栏：左边「共 N 条，第 x / y 页」，右边上一页 / 下一页。extraHtml（如 renderPageSizeSelect 的结果）放在按钮左边
function renderPaginationBar(page, totalPages, total, onPageFnName, extraHtml = '') {
    const safeTotalPages = Math.max(totalPages || 0, 1);
    const safePage = Math.min(Math.max(page || 1, 1), safeTotalPages);
    const buttons = `
            <div style="display:flex;gap:8px;">
                <button class="btn-secondary" style="padding:4px 12px;font-size:12px;"
                    ${safePage <= 1 ? 'disabled' : ''}
                    onclick="${/* html-safe: 代码里写死的函数名 */ onPageFnName}(${safePage - 1})">${escapeHtml(t('common.pager.prev'))}</button>
                <button class="btn-secondary" style="padding:4px 12px;font-size:12px;"
                    ${safePage >= safeTotalPages ? 'disabled' : ''}
                    onclick="${/* html-safe: 代码里写死的函数名 */ onPageFnName}(${safePage + 1})">${escapeHtml(t('common.pager.next'))}</button>
            </div>`;
    const right = extraHtml
        ? `
            <div style="display:flex;align-items:center;gap:12px;flex-wrap:wrap;">
                ${/* html-safe: 调用方传入的分页控件 HTML */ extraHtml}
                ${/* html-safe: 上面拼好的按钮 */ buttons}
            </div>`
        : buttons;
    return `
        <div style="display:flex;justify-content:space-between;align-items:center;margin-top:12px;flex-wrap:wrap;gap:8px;">
            <span style="font-size:13px;color:#6b7280;">${escapeHtml(t('common.pager.summary', { total: Number(total) || 0, page: safePage, pages: safeTotalPages }))}</span>
            ${/* html-safe: 上面拼好的按钮区 */ right}
        </div>
    `;
}

// 注册到全局作用域
// 下拉框保留当前值：编辑表单时，当前值对应的关联项已停用或已不存在，不在选项列表里，
// 浏览器会默认选中第一项或空项，保存时悄悄换掉。这里补一项并选中，照原值提交，能不能保存由后端决定。
// text 是显示文案（调用方用 common.optionDisabled / common.optionMissing 等拼好），state 记在 data-kept-state 上，
// 保存时可以据此判断（例如 'disabled'、'missing'）。
function keptOptionHtml(value, text, state) {
    return `<option value="${escapeHtml(value)}" selected data-kept-state="${escapeHtml(state || '')}">${escapeHtml(text)}</option>`;
}

// 渲染完下拉框后调用：value 为空或已经在选项里时什么也不做；否则补上 keptOptionHtml 并选中，返回 true
function keepSelectValue(select, value, text, state) {
    if (!select || value == null || String(value) === '') return false;
    const current = String(value);
    if (Array.from(select.options).some(o => o.value === current)) {
        select.value = current;
        return false;
    }
    select.insertAdjacentHTML('beforeend', keptOptionHtml(current, text == null || text === '' ? current : text, state));
    select.value = current;
    return true;
}

/**
 * 按角色代码选角色的下拉框（首次登录自动建号的默认角色：LDAP、企业版单点登录共用）：
 * 读 /api/role/list 填选项；后端标了 grantable=false（角色里有自己没有的权限）的置灰，已保存的当前值保持可选；
 * 没有读角色列表的权限时至少保留当前值。选中含「全部权限 *」的角色时，在下拉框后面显示红字提示。
 * options：emptyLabel（有则加一项「不分配角色」）、notGrantableTitle（置灰项的提示）、
 * wildcardWarning（含 * 时的提示文字）、warningClass（提示节点的 class，默认 role-wildcard-warning）。
 * 返回含 * 的角色代码集合。
 */
async function fillRoleCodeSelect(select, selected, options) {
    if (!select) return new Set();
    const opts = options || {};
    let roles = [];
    try {
        const resp = await fetch('/api/role/list');
        if (resp.ok) {
            const data = await resp.json();
            roles = Array.isArray(data) ? data : (data && Array.isArray(data.records) ? data.records : []);
        }
    } catch (e) {
        roles = [];
    }
    const html = opts.emptyLabel != null ? [('<option value="">' + escapeHtml(opts.emptyLabel) + '</option>')] : [];
    const codes = new Set();
    const wildcard = new Set();
    roles.forEach(r => {
        if (!r || !r.code) return;
        codes.add(r.code);
        if ((r.permissions || []).some(p => p && p.code === '*')) {
            wildcard.add(r.code);
        }
        const locked = r.grantable === false && r.code !== selected;
        const lockAttrs = locked ? ` disabled title="${escapeHtml(opts.notGrantableTitle || '')}"` : '';
        html.push(`<option value="${escapeHtml(r.code)}"${lockAttrs}>${escapeHtml(r.name || r.code)}（${escapeHtml(r.code)}）</option>`);
    });
    if (selected && !codes.has(selected)) {
        html.push(`<option value="${escapeHtml(selected)}">${escapeHtml(selected)}</option>`);
    }
    select.innerHTML = html.join('');
    select.value = selected || '';
    select._roleWildcardCodes = wildcard;
    if (opts.wildcardWarning) {
        let warning = select.id ? document.getElementById(select.id + 'Warning') : null;
        if (!warning) {
            warning = document.createElement('small');
            if (select.id) warning.id = select.id + 'Warning';
            warning.className = opts.warningClass || 'role-wildcard-warning';
            warning.setAttribute('role', 'alert');
            select.insertAdjacentElement('afterend', warning);
        }
        warning.textContent = opts.wildcardWarning;
        if (!select._roleWarningBound) {
            select._roleWarningBound = true;
            select.addEventListener('change', () => {
                warning.hidden = !(select._roleWildcardCodes || new Set()).has(select.value);
            });
        }
        warning.hidden = !wildcard.has(select.value);
    }
    return wildcard;
}

// 异步回填标记：表单先显示、内容（步骤、模块等）随后才逐个异步加进来时，回填期间给 el 打上 data-filling，
// 保存前用 isFilling 检查，加载完之前不保存，避免只保存已加载出来的那部分。同一元素叠加多次时按次数计，全部结束才去掉
async function withFilling(el, fn) {
    if (!el) return fn();
    el.dataset.filling = String((parseInt(el.dataset.filling, 10) || 0) + 1);
    try {
        return await fn();
    } finally {
        const left = (parseInt(el.dataset.filling, 10) || 1) - 1;
        if (left > 0) {
            el.dataset.filling = String(left);
        } else {
            delete el.dataset.filling;
        }
    }
}

// root 自己或里面有元素还在回填（withFilling）时返回 true
function isFilling(root) {
    return !!root && (root.hasAttribute('data-filling') || !!root.querySelector('[data-filling]'));
}

window.renderTableMessage = renderTableMessage;
window.fillRoleCodeSelect = fillRoleCodeSelect;
window.renderListLoadFailed = renderListLoadFailed;
window.markFieldInvalid = markFieldInvalid;
window.clearFieldInvalid = clearFieldInvalid;
window.readReplicasInput = readReplicasInput;
window.renderPageSizeSelect = renderPageSizeSelect;
window.renderPaginationBar = renderPaginationBar;
window.loadEnvs = loadEnvs;
window.loadServicesForSelect = loadServicesForSelect;
window.getServicesList = getServicesList;
window.loadNodesForSelect = loadNodesForSelect;
window.refreshGlobalNodes = refreshGlobalNodes;
window.apiGet = apiGet;
window.apiPost = apiPost;
window.apiPut = apiPut;
window.apiDelete = apiDelete;
window.handleApiError = handleApiError;
window.escapeHtml = escapeHtml;
window.formatDate = formatDate;
window.formatDateTime = formatDateTime;
window.formatStatus = formatStatus;
window.onPageVisible = onPageVisible;
window.debounce = debounce;
window.throttle = throttle;
window.runExclusive = runExclusive;
window.keptOptionHtml = keptOptionHtml;
window.keepSelectValue = keepSelectValue;
window.withFilling = withFilling;
window.isFilling = isFilling;

// ============================================
// 表格行的「更多」菜单（上线任务、节点等列表共用）
// - 主操作直接放在行里，其余操作收进 ⋯ 按钮弹出的菜单，操作列始终一行
// - 菜单挂在 body 上、固定定位，不会被表格的横向滚动容器裁掉
// - 菜单项：{ label, title?, fn, args, tone?: 'danger', disabled?, reason?, separated?, hint? }
//   hint 是鼠标悬停的说明（不改显示文字）
//   fn 是挂在 window 上的函数名，点击后关闭菜单再调用 window[fn](...args)
// ============================================
let rowActionMenuState = null;

function closeRowActionMenu(restoreFocus) {
    if (!rowActionMenuState) return;
    const { menu, trigger } = rowActionMenuState;
    menu.remove();
    trigger.setAttribute('aria-expanded', 'false');
    document.removeEventListener('mousedown', onRowActionMenuOutside, true);
    window.removeEventListener('scroll', onRowActionMenuViewportChange, true);
    window.removeEventListener('resize', onRowActionMenuViewportChange);
    rowActionMenuState = null;
    if (restoreFocus && trigger.isConnected) trigger.focus();
}

function onRowActionMenuOutside(e) {
    if (!rowActionMenuState) return;
    if (rowActionMenuState.menu.contains(e.target) || rowActionMenuState.trigger.contains(e.target)) return;
    closeRowActionMenu(false);
}

function onRowActionMenuViewportChange(e) {
    // 菜单自身滚动不算
    if (rowActionMenuState && e && e.target && rowActionMenuState.menu.contains(e.target)) return;
    closeRowActionMenu(false);
}

function onRowActionMenuKeydown(e) {
    if (!rowActionMenuState) return;
    const items = Array.from(rowActionMenuState.menu.querySelectorAll('[role="menuitem"]:not([aria-disabled="true"])'));
    const i = items.indexOf(document.activeElement);
    if (e.key === 'Escape') {
        e.preventDefault();
        closeRowActionMenu(true);
    } else if (e.key === 'Tab') {
        closeRowActionMenu(false);
    } else if (e.key === 'ArrowDown' || e.key === 'ArrowUp') {
        e.preventDefault();
        if (!items.length) return;
        const next = e.key === 'ArrowDown' ? (i + 1) % items.length : (i - 1 + items.length) % items.length;
        items[next].focus();
    } else if (e.key === 'Home' || e.key === 'End') {
        e.preventDefault();
        if (items.length) items[e.key === 'Home' ? 0 : items.length - 1].focus();
    }
}

/** 打开或关闭 trigger 对应的「更多」菜单；再次点击同一个按钮关闭 */
function toggleRowActionMenu(trigger, items, ariaLabel) {
    const reopen = !rowActionMenuState || rowActionMenuState.trigger !== trigger;
    closeRowActionMenu(false);
    if (!reopen || !items || !items.length) return;

    const menu = document.createElement('div');
    menu.className = 'row-menu';
    menu.setAttribute('role', 'menu');
    menu.setAttribute('aria-label', ariaLabel || t('common.moreActions'));
    items.forEach(a => {
        if (a.separated) {
            const sep = document.createElement('div');
            sep.className = 'row-menu-sep';
            sep.setAttribute('role', 'separator');
            menu.appendChild(sep);
        }
        const item = document.createElement('button');
        item.type = 'button';
        item.className = 'row-menu-item' + (a.tone === 'danger' ? ' is-danger' : '');
        item.setAttribute('role', 'menuitem');
        if (a.hint) item.title = a.hint;
        const label = document.createElement('span');
        label.textContent = a.title || a.label;
        item.appendChild(label);
        if (a.disabled) {
            item.setAttribute('aria-disabled', 'true');
            item.tabIndex = -1;
            if (a.reason) {
                const reason = document.createElement('span');
                reason.className = 'row-menu-reason';
                reason.textContent = a.reason;
                item.appendChild(reason);
            }
        } else {
            item.addEventListener('click', () => {
                closeRowActionMenu(false);
                const fn = window[a.fn];
                if (typeof fn === 'function') fn(...(a.args || []));
            });
        }
        menu.appendChild(item);
    });
    menu.addEventListener('keydown', onRowActionMenuKeydown);
    document.body.appendChild(menu);

    // 默认在按钮下方右对齐；下方放不下就翻到上方
    const r = trigger.getBoundingClientRect();
    const mw = menu.offsetWidth;
    const mh = menu.offsetHeight;
    const left = Math.max(8, Math.min(r.right - mw, window.innerWidth - mw - 8));
    const below = r.bottom + 4;
    const top = below + mh > window.innerHeight - 8 ? Math.max(8, r.top - mh - 4) : below;
    menu.style.left = left + 'px';
    menu.style.top = top + 'px';

    trigger.setAttribute('aria-expanded', 'true');
    rowActionMenuState = { menu, trigger };
    document.addEventListener('mousedown', onRowActionMenuOutside, true);
    window.addEventListener('scroll', onRowActionMenuViewportChange, true);
    window.addEventListener('resize', onRowActionMenuViewportChange);
    const first = menu.querySelector('[role="menuitem"]:not([aria-disabled="true"])');
    if (first) first.focus();
}

/**
 * ⋯ 按钮的 HTML。onclickJs 由调用方用写死的函数名和数字参数拼成（不含用户输入）；
 * hasItems 为 false 时输出同宽的占位，保证各行操作对齐。
 */
function rowMoreButtonHtml(onclickJs, hasItems, label, attrs) {
    if (!hasItems) return '<span class="row-more-placeholder" aria-hidden="true"></span>';
    const text = escapeHtml(label || t('common.moreActions'));
    const extra = attrs ? ' ' + attrs : '';
    return `<button type="button" class="row-more" aria-haspopup="menu" aria-expanded="false" title="${text}" aria-label="${text}"${/* html-safe: 调用方已转义的属性 */ extra} onclick="${/* html-safe: 调用方写死的函数名和数字参数 */ onclickJs}">`
        + '<svg viewBox="0 0 24 24" width="16" height="16" fill="currentColor" aria-hidden="true"><circle cx="5" cy="12" r="1.8"/><circle cx="12" cy="12" r="1.8"/><circle cx="19" cy="12" r="1.8"/></svg>'
        + '</button>';
}

/**
 * 列表行操作列的公共写法：主操作原样放在行里，其余操作（删除等危险操作）收进 ⋯「更多」菜单。
 *   renderRowActions(主操作 HTML, 菜单项[, { className, label, placeholder }])
 * - primaryHtml：行内按钮的 HTML，由调用方拼好并转义；
 * - menuItems：菜单项，字段同 toggleRowActionMenu（{ label, title?, fn, args, tone?: 'danger', disabled?, reason?, separated?, hint? }），
 *   fn 是 window 上的函数名，args 只放数字、字符串等能 JSON 序列化的值；菜单项转成 JSON 放在 ⋯ 按钮的 data-row-menu 上，
 *   不需要各模块自己登记；删除项写 tone: 'danger'，点了仍调原来的删除函数（原确认弹窗）；
 * - 不能用的项 disabled: true 并写 reason，菜单里置灰显示原因；
 * - 没有菜单项时不出 ⋯（options.placeholder 为 true 时输出同宽占位，保证各行对齐）；
 * - options.className：外层 div 的类名，默认 table-actions。
 */
function renderRowActions(primaryHtml, menuItems, options) {
    const opts = options || {};
    const items = (menuItems || []).filter(Boolean);
    let more = '';
    if (items.length) {
        more = rowMoreButtonHtml('openRowActionMenu(this)', true, opts.label,
            `data-row-menu="${escapeHtml(JSON.stringify(items))}"`);
    } else if (opts.placeholder) {
        more = rowMoreButtonHtml('', false);
    }
    return `<div class="${escapeHtml(opts.className || 'table-actions')}">${/* html-safe: 调用方已转义的按钮 HTML */ primaryHtml || ''}${/* html-safe: 上面生成 */ more}</div>`;
}

/** renderRowActions 生成的 ⋯ 按钮的点击处理：读 data-row-menu 里的菜单项打开菜单 */
function openRowActionMenu(trigger) {
    let items = [];
    try {
        items = JSON.parse(trigger.getAttribute('data-row-menu') || '[]');
    } catch (e) {
        items = [];
    }
    toggleRowActionMenu(trigger, items, trigger.getAttribute('aria-label'));
}

/** 局部刷新一行时更新 ⋯ 按钮的菜单项（如轮询后删除项的可用状态变了），不重绘整行 */
function setRowActionMenuItems(trigger, items) {
    if (trigger) trigger.setAttribute('data-row-menu', JSON.stringify((items || []).filter(Boolean)));
}

window.toggleRowActionMenu = toggleRowActionMenu;
window.closeRowActionMenu = closeRowActionMenu;
window.rowMoreButtonHtml = rowMoreButtonHtml;
window.renderRowActions = renderRowActions;
window.openRowActionMenu = openRowActionMenu;
window.setRowActionMenuItems = setRowActionMenuItems;
