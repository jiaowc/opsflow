// ============================================
// 「我的消息」页（#inbox-section）：分页、按已读状态 / 类型 / 关键字筛选、批量标为已读、删除、清空已读
// 接口见 /api/inbox/page、/read、/delete、/clear-read；只操作当前用户自己的消息。
// 入口在铃铛下拉底部「查看全部」，不在左侧菜单。
// ============================================

const INBOX_PAGE_SIZES = [20, 50, 100];
const INBOX_KEYWORD_MAX = 50;
const INBOX_KNOWN_TYPES = ['pipeline', 'system'];
/** 扩展注册的消息类型：value → 文案 key（如企业版审批扩展注册 approval） */
const inboxExtraTypes = new Map();

const inboxPageState = {
    page: 1,
    size: 20,
    readFlag: '',   // '' 全部 / '0' 未读 / '1' 已读
    msgType: '',
    keyword: '',
    records: [],
    total: 0,
    selected: new Set(),
    expanded: new Set(),
    loadSeq: 0
};

/** 分页查询的参数串：空的筛选项不带；关键字去掉首尾空白、最多 50 个字 */
function buildInboxPageQuery(state) {
    const params = new URLSearchParams();
    params.set('page', String(Math.max(1, parseInt(state.page, 10) || 1)));
    params.set('size', String(parseInt(state.size, 10) || 20));
    if (state.readFlag === '0' || state.readFlag === '1') params.set('readFlag', state.readFlag);
    if (state.msgType) params.set('msgType', state.msgType);
    const keyword = String(state.keyword || '').trim().slice(0, INBOX_KEYWORD_MAX);
    if (keyword) params.set('keyword', keyword);
    return params.toString();
}
window.buildInboxPageQuery = buildInboxPageQuery;

function inboxTypeLabel(msgType) {
    if (INBOX_KNOWN_TYPES.includes(msgType)) return t('inbox.type.' + msgType);
    if (inboxExtraTypes.has(msgType)) return t(inboxExtraTypes.get(msgType));
    return msgType || '-';
}

/**
 * 扩展点：登记一种消息类型（社区版只有流水线、系统两种）。类型筛选里追加一项（文案随界面语言切换），
 * 列表的类型列显示其名称；同一类型重复登记只保留一项。
 * @param {string} value    消息的 msgType
 * @param {string} labelKey 显示名称的文案 key，由扩展自己的文案包提供
 */
function registerInboxMessageType(value, labelKey) {
    if (!value || !labelKey || INBOX_KNOWN_TYPES.includes(value)) return;
    inboxExtraTypes.set(value, labelKey);
    syncInboxTypeOptions();
}
window.registerInboxMessageType = registerInboxMessageType;

/** 把扩展登记的类型补进类型筛选（登记时页面结构可能还没生成，打开页面时再补一次） */
function syncInboxTypeOptions() {
    const select = document.getElementById('inboxTypeFilter');
    if (!select) return;
    inboxExtraTypes.forEach((labelKey, value) => {
        let option = Array.from(select.options).find(o => o.value === value);
        if (!option) {
            option = document.createElement('option');
            option.value = value;
            select.appendChild(option);
        }
        option.setAttribute('data-i18n', labelKey);
        option.textContent = t(labelKey);
    });
}

function isInboxUnread(m) {
    return m.readFlag === 0 || m.readFlag === '0';
}

function inboxHasFilter() {
    return !!(inboxPageState.readFlag || inboxPageState.msgType || String(inboxPageState.keyword || '').trim());
}

/** 当前页里被勾选、且仍在本页的消息 id（翻页、改筛选后勾选清空） */
function inboxSelectedIds() {
    const onPage = new Set(inboxPageState.records.map(m => String(m.id)));
    return Array.from(inboxPageState.selected).filter(id => onPage.has(id)).map(id => Number(id));
}
window.inboxSelectedIds = inboxSelectedIds;

async function loadInboxPage() {
    const body = document.getElementById('inboxPageList');
    if (!body) return;
    syncInboxToolbar();
    const seq = ++inboxPageState.loadSeq;
    if (!inboxPageState.records.length) {
        body.innerHTML = `<tr><td colspan="5" class="inbox-page-empty">${escapeHtml(t('common.loading'))}</td></tr>`;
    }
    try {
        const resp = await fetch('/api/inbox/page?' + buildInboxPageQuery(inboxPageState));
        if (!resp.ok) throw new Error(await handleApiError(resp));
        const data = await resp.json() || {};
        if (seq !== inboxPageState.loadSeq) return;
        const records = Array.isArray(data.records) ? data.records : [];
        const total = Number(data.total) || 0;
        const pages = Math.max(1, Math.ceil(total / inboxPageState.size));
        // 删光了当前页（不是第 1 页）：退回到最后一页再取一次
        if (!records.length && inboxPageState.page > pages) {
            inboxPageState.page = pages;
            return loadInboxPage();
        }
        inboxPageState.records = records;
        inboxPageState.total = total;
        renderInboxPage();
    } catch (e) {
        if (seq !== inboxPageState.loadSeq) return;
        inboxPageState.records = [];
        body.innerHTML = `<tr><td colspan="5" class="inbox-page-empty is-error">${escapeHtml(t('inbox.loadFailed'))}: ${escapeHtml(e.message || e)}</td></tr>`;
        const pager = document.getElementById('inboxPagePager');
        if (pager) pager.innerHTML = '';
    }
}
window.loadInboxPage = loadInboxPage;

function renderInboxPage() {
    const body = document.getElementById('inboxPageList');
    if (!body) return;
    const records = inboxPageState.records;
    if (!records.length) {
        const text = inboxHasFilter() ? t('inbox.emptyFiltered') : t('inbox.emptyAll');
        body.innerHTML = `<tr><td colspan="5" class="inbox-page-empty">${escapeHtml(text)}</td></tr>`;
    } else {
        body.innerHTML = records.map(renderInboxRow).join('');
    }
    renderInboxSelectionBar();
    const pager = document.getElementById('inboxPagePager');
    if (pager) {
        const pages = Math.max(1, Math.ceil(inboxPageState.total / inboxPageState.size));
        pager.innerHTML = renderPaginationBar(inboxPageState.page, pages, inboxPageState.total, 'gotoInboxPage',
            renderPageSizeSelect(inboxPageState.size, 'changeInboxPageSize', INBOX_PAGE_SIZES));
    }
}

function renderInboxRow(m) {
    const id = String(m.id);
    const unread = isInboxUnread(m);
    const expanded = inboxPageState.expanded.has(id);
    const checked = inboxPageState.selected.has(id) ? ' checked' : '';
    const title = m.title || t('inbox.defaultTitle');
    const time = m.createTime ? formatDateTime(m.createTime) : '-';
    const numId = Number(m.id);
    const goBtn = m.linkPath
        ? `<button type="button" class="btn-edit" onclick="openInboxPageLink(${numId})">${escapeHtml(t('inbox.action.go'))}</button>`
        : '';
    const row = `
        <tr class="inbox-row${unread ? ' is-unread' : ''}${expanded ? ' is-expanded' : ''}" data-id="${escapeHtml(id)}">
            <td class="col-check"><input type="checkbox" class="inbox-row-check" title="${escapeHtml(t('inbox.selectOne'))}"${checked}
                onchange="toggleInboxSelect(${numId}, this.checked)"></td>
            <td class="inbox-col-title">
                <button type="button" class="inbox-title-btn" aria-expanded="${/* html-safe: 布尔值 */ expanded}" onclick="toggleInboxMessage(${numId})">
                    ${unread ? `<span class="inbox-unread-dot" title="${escapeHtml(t('inbox.unreadMark'))}"><span class="sr-only">${escapeHtml(t('inbox.unreadMark'))}</span></span>` : ''}
                    <span class="inbox-title-text">${escapeHtml(title)}</span>
                </button>
            </td>
            <td class="inbox-col-type">${escapeHtml(inboxTypeLabel(m.msgType))}</td>
            <td class="inbox-col-time">${escapeHtml(time)}</td>
            <td class="col-actions">
                <button type="button" class="btn-edit" onclick="toggleInboxMessage(${numId})">${escapeHtml(t(expanded ? 'inbox.action.collapse' : 'inbox.action.view'))}</button>
                ${/* html-safe: 上面已转义 */ goBtn}
                <button type="button" class="btn-danger" onclick="deleteInboxMessage(${numId})">${escapeHtml(t('common.delete'))}</button>
            </td>
        </tr>`;
    if (!expanded) return row;
    const content = m.content ? escapeHtml(m.content) : `<span class="inbox-detail-empty">${escapeHtml(t('inbox.noContent'))}</span>`;
    return row + `
        <tr class="inbox-detail-row" data-detail-for="${escapeHtml(id)}">
            <td></td>
            <td colspan="4"><div class="inbox-detail">${/* html-safe: 已转义 */ content}</div></td>
        </tr>`;
}

function renderInboxSelectionBar() {
    const ids = inboxSelectedIds();
    const bar = document.getElementById('inboxBulkBar');
    if (bar) {
        bar.hidden = !ids.length;
        const count = bar.querySelector('[data-inbox-selected-count]');
        if (count) count.textContent = t('inbox.selected', { n: ids.length });
    }
    const all = document.getElementById('inboxSelectAll');
    if (all) {
        const n = inboxPageState.records.length;
        all.checked = n > 0 && ids.length === n;
        all.indeterminate = ids.length > 0 && ids.length < n;
        all.disabled = n === 0;
    }
}

/** 工具栏控件跟状态保持一致（从别处进来、或切换语言重画后） */
function syncInboxToolbar() {
    document.querySelectorAll('#inbox-section [data-inbox-read]').forEach(btn => {
        const on = btn.getAttribute('data-inbox-read') === inboxPageState.readFlag;
        btn.classList.toggle('is-active', on);
        btn.setAttribute('aria-pressed', String(on));
    });
    syncInboxTypeOptions();
    const type = document.getElementById('inboxTypeFilter');
    if (type && type.value !== inboxPageState.msgType) type.value = inboxPageState.msgType;
}

function resetInboxPaging() {
    inboxPageState.page = 1;
    inboxPageState.selected.clear();
    inboxPageState.expanded.clear();
}

function setInboxReadFilter(value) {
    inboxPageState.readFlag = value === '0' || value === '1' ? value : '';
    resetInboxPaging();
    loadInboxPage();
}
window.setInboxReadFilter = setInboxReadFilter;

function onInboxTypeFilterChange(select) {
    inboxPageState.msgType = select ? select.value : '';
    resetInboxPaging();
    loadInboxPage();
}
window.onInboxTypeFilterChange = onInboxTypeFilterChange;

let inboxKeywordTimer = null;
function onInboxKeywordInput(input) {
    clearTimeout(inboxKeywordTimer);
    inboxKeywordTimer = setTimeout(() => {
        const value = (input ? input.value : '').slice(0, INBOX_KEYWORD_MAX);
        if (value.trim() === String(inboxPageState.keyword || '').trim()) return;
        inboxPageState.keyword = value;
        resetInboxPaging();
        loadInboxPage();
    }, 300);
}
window.onInboxKeywordInput = onInboxKeywordInput;

function gotoInboxPage(page) {
    inboxPageState.page = Math.max(1, parseInt(page, 10) || 1);
    inboxPageState.selected.clear();
    inboxPageState.expanded.clear();
    loadInboxPage();
}
window.gotoInboxPage = gotoInboxPage;

function changeInboxPageSize(size) {
    inboxPageState.size = INBOX_PAGE_SIZES.includes(size) ? size : 20;
    resetInboxPaging();
    loadInboxPage();
}
window.changeInboxPageSize = changeInboxPageSize;

function toggleInboxSelect(id, checked) {
    const key = String(id);
    if (checked) inboxPageState.selected.add(key);
    else inboxPageState.selected.delete(key);
    renderInboxSelectionBar();
}
window.toggleInboxSelect = toggleInboxSelect;

function toggleInboxSelectAll(checked) {
    inboxPageState.selected.clear();
    if (checked) inboxPageState.records.forEach(m => inboxPageState.selected.add(String(m.id)));
    document.querySelectorAll('#inboxPageList .inbox-row-check').forEach(cb => { cb.checked = !!checked; });
    renderInboxSelectionBar();
}
window.toggleInboxSelectAll = toggleInboxSelectAll;

function clearInboxSelection() {
    toggleInboxSelectAll(false);
}
window.clearInboxSelection = clearInboxSelection;

function findInboxRecord(id) {
    return inboxPageState.records.find(m => String(m.id) === String(id)) || null;
}

/** 点标题或「查看」：展开 / 收起内容；展开未读消息时标为已读（筛的是未读时，这条留在列表里，下次刷新才消失） */
async function toggleInboxMessage(id) {
    const key = String(id);
    const m = findInboxRecord(id);
    if (!m) return;
    if (inboxPageState.expanded.has(key)) {
        inboxPageState.expanded.delete(key);
        renderInboxPage();
        return;
    }
    inboxPageState.expanded.add(key);
    const wasUnread = isInboxUnread(m);
    if (wasUnread) m.readFlag = 1;
    renderInboxPage();
    if (wasUnread) {
        try {
            const resp = await fetch(`/api/inbox/${encodeURIComponent(m.id)}/read`, { method: 'POST' });
            if (!resp.ok) throw new Error(await handleApiError(resp));
        } catch (e) {
            m.readFlag = 0;
            renderInboxPage();
            notify(t('common.failedWith', { reason: e.message || e }), 'error');
        }
        refreshInboxBadgeSafe();
    }
}
window.toggleInboxMessage = toggleInboxMessage;

function refreshInboxBadgeSafe() {
    if (typeof window.refreshInboxBadge === 'function') window.refreshInboxBadge();
}

/** 「前往」：先标为已读，再按铃铛里同样的规则跳转（openInboxMessage） */
function openInboxPageLink(id) {
    const m = findInboxRecord(id);
    if (!m || !m.linkPath) return;
    if (typeof window.openInboxMessage === 'function') {
        window.openInboxMessage(m.id, m.linkPath);
    }
}
window.openInboxPageLink = openInboxPageLink;

async function postInboxJson(url, payload) {
    const resp = await fetch(url, {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: payload === undefined ? undefined : JSON.stringify(payload)
    });
    if (!resp.ok) throw new Error(await handleApiError(resp));
    try {
        return await resp.json() || {};
    } catch (e) {
        return {};
    }
}

async function batchReadInbox() {
    const ids = inboxSelectedIds();
    if (!ids.length) return;
    try {
        const data = await postInboxJson('/api/inbox/read', { ids });
        notify(t('inbox.msg.markedRead', { n: Number(data.updated) || 0 }), 'success');
        inboxPageState.selected.clear();
        await loadInboxPage();
    } catch (e) {
        notify(t('common.failedWith', { reason: e.message || e }), 'error');
    }
    refreshInboxBadgeSafe();
}
window.batchReadInbox = batchReadInbox;

async function deleteInboxIds(ids, message) {
    if (!ids.length) return;
    if (!await confirmDialog(message)) return;
    try {
        const data = await postInboxJson('/api/inbox/delete', { ids });
        notify(t('inbox.msg.deleted', { n: Number(data.deleted) || 0 }), 'success');
        ids.forEach(id => {
            inboxPageState.selected.delete(String(id));
            inboxPageState.expanded.delete(String(id));
        });
        await loadInboxPage();
    } catch (e) {
        notify(t('common.failedWith', { reason: e.message || e }), 'error');
    }
    refreshInboxBadgeSafe();
}

function batchDeleteInbox() {
    const ids = inboxSelectedIds();
    return deleteInboxIds(ids, t('inbox.confirm.deleteSelected', { n: ids.length }));
}
window.batchDeleteInbox = batchDeleteInbox;

function deleteInboxMessage(id) {
    return deleteInboxIds([Number(id)], t('inbox.confirm.deleteOne'));
}
window.deleteInboxMessage = deleteInboxMessage;

async function markAllInboxReadOnPage() {
    try {
        await postInboxJson('/api/inbox/read-all');
        notify(t('inbox.msg.allRead'), 'success');
        await loadInboxPage();
    } catch (e) {
        notify(t('common.failedWith', { reason: e.message || e }), 'error');
    }
    refreshInboxBadgeSafe();
}
window.markAllInboxReadOnPage = markAllInboxReadOnPage;

/** 清空已读：先取已读总数写进确认框；没有已读消息时直接提示 */
async function clearReadInbox() {
    let total;
    try {
        const resp = await fetch('/api/inbox/page?readFlag=1&size=1');
        if (!resp.ok) throw new Error(await handleApiError(resp));
        total = Number((await resp.json() || {}).total) || 0;
    } catch (e) {
        notify(t('common.failedWith', { reason: e.message || e }), 'error');
        return;
    }
    if (!total) {
        notify(t('inbox.msg.noRead'));
        return;
    }
    if (!await confirmDialog(t('inbox.confirm.clearRead', { n: total }))) return;
    try {
        const data = await postInboxJson('/api/inbox/clear-read');
        notify(t('inbox.msg.deleted', { n: Number(data.deleted) || 0 }), 'success');
        resetInboxPaging();
        await loadInboxPage();
    } catch (e) {
        notify(t('common.failedWith', { reason: e.message || e }), 'error');
    }
    refreshInboxBadgeSafe();
}
window.clearReadInbox = clearReadInbox;
