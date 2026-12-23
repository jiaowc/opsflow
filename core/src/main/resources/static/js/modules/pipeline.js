// ============================================
// 平台原生 Pipeline 视图模块
// ============================================

let currentPipelineJobId = null;
let pipelinePollTimer = null;
let pipelinePollTick = null;
let pipelineStageViewPage = 1;
/** 深链（站内信、通知卡片、工作台）指定要标「当前」的那次构建；从列表正常进入时为 null */
let pipelineDetailFocusJobId = null;
/** 用于丢弃过期的列表/阶段视图渲染，避免轮询把详情页盖回列表 */
let pipelineListRenderToken = 0;
let pipelineStageRenderToken = 0;

/** 当前选中的流水线视图（null = 全部任务） */
let currentPipelineViewId = null;
let currentPipelineViewEnvId = null;
let pipelineViewCache = [];
const PIPELINE_VIEW_STORAGE_KEY = 'opsflow_pipeline_view_id';

const PIPELINE_PAGE_SIZE_KEY = 'opsflow_pipeline_page_size';
const PIPELINE_PAGE_SIZE_OPTIONS = [10, 20, 50];
const PIPELINE_LIST_PAGE_SIZE_KEY = 'opsflow.pipeline.listPageSize';
let pipelineListPage = 1;
let pipelineJobSearchKeyword = '';
let pipelineSearchTimer = null;
const PIPELINE_GIT_TYPE_OPTIONS = [
    // label 用 getter：随当前语言变化，不在加载时固定
    { value: 'branch', get label() { return t('pipeline.ref.branch'); } },
    { value: 'tag', label: 'Tag' }
];

function renderPipelineGitTypeOptions(selected) {
    const current = selected === 'tag' ? 'tag' : 'branch';
    return PIPELINE_GIT_TYPE_OPTIONS.map(opt => {
        const sel = current === opt.value ? ' selected' : '';
        return `<option value="${escapeHtml(opt.value)}"${sel}>${escapeHtml(opt.label)}</option>`;
    }).join('');
}

function getPipelineGitTypeLabel(gitType) {
    return gitType === 'tag' ? 'Tag' : t('pipeline.ref.branch');
}

const pipelineListGitRefsCache = new Map();

function normalizePipelineGitType(gitType) {
    return gitType === 'tag' ? 'tag' : 'branch';
}

function buildPipelineListGitRefsCacheKey(serviceId, gitType) {
    return `${serviceId}|${normalizePipelineGitType(gitType)}`;
}

async function fetchPipelineListGitRefs(serviceId, gitType) {
    const key = buildPipelineListGitRefsCacheKey(serviceId, gitType);
    if (pipelineListGitRefsCache.has(key)) {
        return pipelineListGitRefsCache.get(key);
    }
    const type = normalizePipelineGitType(gitType);
    const response = await fetch(`/api/build/service/${serviceId}/branches?type=${encodeURIComponent(type)}`);
    if (!response.ok) {
        // 拉取失败不缓存，下次展开时重试
        return [];
    }
    let refs = await response.json();
    if (!Array.isArray(refs)) {
        refs = [];
    }
    const list = [...new Set(refs.filter(r => r && String(r).trim()))];
    pipelineListGitRefsCache.set(key, list);
    return list;
}

function canRetryCdPipelineJob(job) {
    return !!job.managedJob && job.retryable === true;
}

function resolvePipelineRunJobId(job) {
    if (job.managedJob) {
        return job.latestBuildId || job.id;
    }
    return job.id;
}


function isPipelineRunDisabled(job) {
    if (typeof hasPermission === 'function' && !hasPermission('pipeline:run')) {
        return true;
    }
    if (job.operable === false) {
        return true;
    }
    if (job.building) {
        return true;
    }
    if (job.managedJob) {
        return !canRetryCdPipelineJob(job);
    }
    return false;
}

function getPipelineRunButtonLabel(job) {
    if (typeof hasPermission === 'function' && !hasPermission('pipeline:run')) {
        return t('common.noPermission');
    }
    if (job.building) {
        return t('pipeline.run.running');
    }
    if (job.managedJob) {
        if (canRetryCdPipelineJob(job)) {
            return t('pipeline.run.retry');
        }
        if (job.status === 'SUCCESS') {
            return t('pipeline.run.done');
        }
        if (job.blockedReason) {
            return job.blockedReason;
        }
        return t('pipeline.run.waiting');
    }
    return t('pipeline.run.run');
}

function getPipelineRunButtonTitle(job) {
    if (typeof hasPermission === 'function' && !hasPermission('pipeline:run')) {
        return t('pipeline.run.noPermission');
    }
    if (job.operable === false) {
        return t('pipeline.msg.notOperable');
    }
    if (job.managedJob && job.blockedReason && !canRetryCdPipelineJob(job)) {
        return job.blockedReason;
    }
    if (job.managedJob && canRetryCdPipelineJob(job)) {
        return t('pipeline.run.retryHint');
    }
    return '';
}

/** 「回滚部署」可回滚所有环境；「回滚非生产环境」只能回滚非生产环境（生产回滚属社区版，不需要 License） */
function hasRollbackPermissionFor(job) {
    if (typeof hasPermission !== 'function') {
        return true;
    }
    if (job && job.prodEnv) {
        return hasPermission('pipeline:rollback');
    }
    return hasPermission('pipeline:rollback')
        || hasPermission('pipeline:rollback:nonprod');
}

function canRollbackPipelineJob(job) {
    if (!hasRollbackPermissionFor(job)) {
        return false;
    }
    return !!job.rollbackable && !job.building && job.operable !== false;
}

function getPipelineRollbackButtonTitle(job) {
    if (!hasRollbackPermissionFor(job)) {
        return job && job.prodEnv ? t('pipeline.rollback.prodPermission') : t('pipeline.rollback.noPermission');
    }
    if (job.operable === false) {
        return t('pipeline.msg.notOperable');
    }
    if (job.building) {
        return t('pipeline.rollback.running');
    }
    if (job.rollbackable) {
        return t('pipeline.rollback.hint');
    }
    return t('pipeline.rollback.unavailable');
}

function canPipeline(permission) {
    return typeof hasPermission !== 'function' || hasPermission(permission);
}

function renderPipelineGitRefCell(job) {
    if (job.managedJob) {
        const tag = job.branch || '-';
        return `
        <td class="pipeline-git-ref-cell" title="${escapeHtml(`${tag}\n${t('pipeline.ref.fixedHint')}`)}">
            <span class="pipeline-ref-fixed">${escapeHtml(tag)}</span>
        </td>
    `;
    }
    const gitType = normalizePipelineGitType(job.gitType);
    const editable = pipelineRowControlState(job).refEditable;
    const disabledAttr = editable ? '' : ' disabled';
    return `
        <td class="pipeline-git-ref-cell"
            data-job-id="${job.id}"
            data-service-id="${job.serviceId || ''}"
            data-env-id="${job.envId || ''}"
            data-pipeline-template-id="${escapeHtml(job.pipelineTemplateId || '')}"
            data-task-name="${escapeHtml(job.taskName || job.serviceName || '')}"
            data-git-type="${escapeHtml(gitType)}"
            data-editable="${/* html-safe: 布尔值 */ editable}">
            <div class="pipeline-ref-box" data-ref="${escapeHtml(job.branch || '-')}">
                <select class="pipeline-list-git-ref"${disabledAttr} title="${escapeHtml(job.branch || '-')}"
                        data-current-branch="${escapeHtml(job.branch || '')}">
                    <option value="${escapeHtml(job.branch || '')}" selected>${escapeHtml(job.branch || '-')}</option>
                </select>
            </div>
            ${job.webhookEnabled ? ('<span class="pipeline-webhook-badge" title="' + t('pipeline.webhook.label') + '">' + t('pipeline.webhook.badge') + '</span>') : ''}
        </td>
    `;
}

/**
 * 一行任务的编辑、删除按钮和分支下拉是否可用；整表渲染和轮询局部刷新（patchPipelineJobsTable）共用，两边不会不一致。
 */
/**
 * 工作视图列表一行的「更多」菜单：实例、删除（行内只留 运行 / 回滚 / 编辑）。
 * 删除：托管任务（上线任务触发的）删最近一次构建；不能删时置灰，只读成员说明原因。
 */
function pipelineRowMenuItems(job) {
    const items = [{
        label: t('pipeline.instances.button'), hint: t('pipeline.instances.hint'), fn: 'showServiceInstances',
        args: [job.id, `${job.taskName || job.serviceName || ''} · ${job.envName || ''}`]
    }];
    if (canPipeline('pipeline:delete')) {
        const disabled = pipelineRowControlState(job).deleteDisabled;
        items.push({
            label: t('common.delete'), fn: 'deletePipelineTask', args: [job.managedJob ? (job.latestBuildId || job.id) : job.id], tone: 'danger',
            hint: job.managedJob ? t('pipeline.delete.deployTaskHint') : null,
            disabled, reason: disabled && job.operable === false ? t('pipeline.msg.notOperable') : null
        });
    }
    return items;
}

function pipelineRowControlState(job) {
    return {
        editDisabled: job.editable === false || job.operable === false,
        deleteDisabled: job.deletable === false || job.operable === false,
        refEditable: canPipeline('pipeline:edit') && job.editable !== false && !job.building && job.operable !== false
    };
}

/** 分支下拉的宽度（.pipeline-ref-box 按 data-ref 占位）和 title 跟当前选中的分支一致 */
function syncPipelineGitRefBox(refSelect) {
    const option = refSelect.selectedOptions[0];
    const text = option ? option.textContent.trim() : '';
    refSelect.title = text;
    const box = refSelect.closest('.pipeline-ref-box');
    if (box) box.dataset.ref = refSelect.value || text;
}

async function populatePipelineListGitRefSelect(refSelect, serviceId, gitType, selectedRef, editable) {
    if (!refSelect || !serviceId) return;
    refSelect.disabled = true;
    refSelect.innerHTML = ('<option value="">' + t('common.loading') + '</option>');
    try {
        const refs = await fetchPipelineListGitRefs(serviceId, gitType);
        const current = (selectedRef || '').trim();
        const selected = refs.includes(current) ? current : (current || refs[0] || '');
        if (!refs.length) {
            refSelect.innerHTML = selected
                ? `<option value="${escapeHtml(selected)}" selected>${escapeHtml(selected)}</option>`
                : `<option value="">${t('pipeline.ref.noneAvailable', { type: escapeHtml(getPipelineGitTypeLabel(gitType)) })}</option>`;
        } else {
            refSelect.innerHTML = refs.map(ref => {
                const sel = ref === selected ? ' selected' : '';
                return `<option value="${escapeHtml(ref)}"${sel}>${escapeHtml(ref)}</option>`;
            }).join('');
            // 原分支 / Tag 已从仓库删除：保留原值并标注，单元格不显示空白
            if (current && !refs.includes(current)) {
                keepSelectValue(refSelect, current, t('common.optionMissing', { name: current }), 'missing');
            }
        }
        if (selected && refSelect.value !== selected) {
            refSelect.value = selected;
        }
    } catch (error) {
        console.error('Load pipeline list git refs error:', error);
        const fallback = (selectedRef || '').trim();
        refSelect.innerHTML = fallback
            ? `<option value="${escapeHtml(fallback)}" selected>${escapeHtml(fallback)}</option>`
            : ('<option value="">' + t('common.loadFailed') + '</option>');
    }
    syncPipelineGitRefBox(refSelect);
    // 加载期间轮询可能已改了这一行的可编辑状态，以单元格上的最新值为准
    const cell = refSelect.closest('.pipeline-git-ref-cell');
    refSelect.disabled = cell ? cell.getAttribute('data-editable') !== 'true' : !editable;
}

async function initPipelineListGitRefCells(jobs) {
    const cells = document.querySelectorAll('.pipeline-git-ref-cell');
    cells.forEach(cell => {
        const serviceId = parseInt(cell.getAttribute('data-service-id'), 10);
        const editable = cell.getAttribute('data-editable') === 'true';
        const refSelect = cell.querySelector('.pipeline-list-git-ref');
        if (!serviceId || !refSelect) return;
        const gitType = normalizePipelineGitType(cell.getAttribute('data-git-type'));
        const selectedRef = refSelect.value || refSelect.getAttribute('data-current-branch') || '';
        populatePipelineListGitRefSelect(refSelect, serviceId, gitType, selectedRef, editable);
    });
}

async function savePipelineJobGitRef(cell, gitType, branch) {
    const jobId = parseInt(cell.getAttribute('data-job-id'), 10);
    const serviceId = parseInt(cell.getAttribute('data-service-id'), 10);
    const envId = parseInt(cell.getAttribute('data-env-id'), 10);
    const pipelineTemplateId = parseInt(cell.getAttribute('data-pipeline-template-id'), 10);
    const taskName = (cell.getAttribute('data-task-name') || '').trim();
    if (!jobId || !serviceId || !envId || !pipelineTemplateId || !branch) {
        return false;
    }

    const response = await fetch(`/api/pipeline-run/${jobId}`, {
        method: 'PUT',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({
            taskName,
            serviceId,
            envId,
            pipelineTemplateId,
            branch,
            gitType: normalizePipelineGitType(gitType)
        })
    });

    let result = {};
    try {
        result = await response.json();
    } catch (e) {
        result = {};
    }

    if (!response.ok) {
        throw new Error(result.message || result.error || response.statusText || t('common.saveFailed'));
    }
    return true;
}

async function onPipelineListGitRefChange(refSelect) {
    const cell = refSelect.closest('.pipeline-git-ref-cell');
    if (!cell || cell.getAttribute('data-editable') !== 'true') return;

    const gitType = normalizePipelineGitType(cell.getAttribute('data-git-type'));
    const branch = (refSelect.value || '').trim();
    const previous = refSelect.getAttribute('data-current-branch') || '';
    if (!branch || branch === previous) return;

    refSelect.disabled = true;
    try {
        const saved = await savePipelineJobGitRef(cell, gitType, branch);
        if (!saved) {
            // 缺少任务、服务、环境或模版信息，没有发请求：不能当成已保存
            notify(t('pipeline.ref.updateFailed'), 'error');
            refSelect.value = previous;
            return;
        }
        refSelect.setAttribute('data-current-branch', branch);
    } catch (error) {
        console.error('Update pipeline git ref error:', error);
        notify((t('pipeline.ref.updateFailed') + ': ') + error.message);
        refSelect.value = previous;
    } finally {
        syncPipelineGitRefBox(refSelect);
        // 保存期间轮询可能已把这一行改为不可编辑（开始构建等），以单元格上的最新值为准
        refSelect.disabled = cell.getAttribute('data-editable') !== 'true';
    }
}

function bindPipelineListGitRefDelegation() {
    const container = document.getElementById('pipelineJobsView');
    if (!container || container.dataset.gitRefBound === 'true') {
        return;
    }
    container.addEventListener('change', (event) => {
        if (event.target.classList.contains('pipeline-list-git-ref')) {
            onPipelineListGitRefChange(event.target);
        }
    });
    container.dataset.gitRefBound = 'true';
}

function getPipelinePageSize() {
    const saved = parseInt(localStorage.getItem(PIPELINE_PAGE_SIZE_KEY), 10);
    return PIPELINE_PAGE_SIZE_OPTIONS.includes(saved) ? saved : 10;
}

function setPipelinePageSize(size) {
    const normalized = PIPELINE_PAGE_SIZE_OPTIONS.includes(size) ? size : 10;
    localStorage.setItem(PIPELINE_PAGE_SIZE_KEY, String(normalized));
    return normalized;
}

function getPipelineListPageSize() {
    const saved = parseInt(localStorage.getItem(PIPELINE_LIST_PAGE_SIZE_KEY), 10);
    return PIPELINE_PAGE_SIZE_OPTIONS.includes(saved) ? saved : 20;
}

function getPipelineJobSearchKeyword() {
    return (pipelineJobSearchKeyword || '').trim();
}

function applyPipelineJobFilters() {
    const input = document.getElementById('pipelineSearchInput');
    const next = ((input && input.value) || '').trim();
    if (pipelineSearchTimer) {
        clearTimeout(pipelineSearchTimer);
    }
    pipelineSearchTimer = setTimeout(() => {
        pipelineJobSearchKeyword = next;
        pipelineListPage = 1;
        renderPipelineListPage();
    }, 300);
}
window.applyPipelineJobFilters = applyPipelineJobFilters;

function fetchCurrentPipelineListPage() {
    return fetchPipelineJobsPage(pipelineListPage, getPipelineListPageSize());
}

function gotoPipelineListPage(page) {
    pipelineListPage = Math.max(parseInt(page, 10) || 1, 1);
    renderPipelineListPage();
}
window.gotoPipelineListPage = gotoPipelineListPage;

function changePipelineListPageSize(size) {
    const normalized = PIPELINE_PAGE_SIZE_OPTIONS.includes(size) ? size : 20;
    localStorage.setItem(PIPELINE_LIST_PAGE_SIZE_KEY, String(normalized));
    pipelineListPage = 1;
    renderPipelineListPage();
}
window.changePipelineListPageSize = changePipelineListPageSize;

async function fetchPipelineJobsPage(page, pageSize) {
    const params = new URLSearchParams();
    params.set('page', String(page || 1));
    params.set('pageSize', String(pageSize || 10));
    if (currentPipelineViewEnvId) {
        params.set('envId', String(currentPipelineViewEnvId));
    }
    const projectId = typeof getCurrentProjectId === 'function' ? getCurrentProjectId() : '';
    if (projectId) {
        params.set('projectId', projectId);
    }
    const keyword = getPipelineJobSearchKeyword();
    if (keyword) {
        params.set('keyword', keyword);
    }
    const response = await fetch(`/api/pipeline-run/jobs?${params.toString()}`);
    if (!response.ok) {
        throw new Error(await handleApiError(response));
    }
    return response.json();
}

async function loadPipelineViews(force) {
    if (!force && pipelineViewCache.length > 0) {
        return pipelineViewCache;
    }
    try {
        const response = await fetch('/api/pipeline-view/list');
        if (response.ok) {
            pipelineViewCache = await response.json() || [];
        } else {
            pipelineViewCache = [];
        }
    } catch (e) {
        console.warn('Load pipeline views failed', e);
        pipelineViewCache = [];
    }
    return pipelineViewCache;
}

function canManagePipelineViews() {
    return typeof hasPermission === 'function' && hasPermission('pipeline_config:manage');
}

function restoreSelectedPipelineView() {
    // 进入流水线页：优先恢复上次选择（仍有权限），否则展示排序第一位的视图
    if (pipelineViewCache.length > 0) {
        const saved = localStorage.getItem(PIPELINE_VIEW_STORAGE_KEY);
        if (saved && saved !== 'all') {
            const matched = pipelineViewCache.find(v => String(v.id) === String(saved));
            if (matched) {
                currentPipelineViewId = matched.id;
                currentPipelineViewEnvId = matched.envId;
                return;
            }
        }
        if (saved === 'all' && canManagePipelineViews()) {
            currentPipelineViewId = null;
            currentPipelineViewEnvId = null;
            return;
        }
        const first = pipelineViewCache[0];
        currentPipelineViewId = first.id;
        currentPipelineViewEnvId = first.envId;
        localStorage.setItem(PIPELINE_VIEW_STORAGE_KEY, String(first.id));
        return;
    }
    currentPipelineViewId = null;
    currentPipelineViewEnvId = null;
    localStorage.removeItem(PIPELINE_VIEW_STORAGE_KEY);
}

function selectPipelineView(viewId) {
    if (viewId == null || viewId === '' || viewId === 'all') {
        if (!canManagePipelineViews()) {
            return;
        }
        currentPipelineViewId = null;
        currentPipelineViewEnvId = null;
        localStorage.setItem(PIPELINE_VIEW_STORAGE_KEY, 'all');
    } else {
        const view = pipelineViewCache.find(v => String(v.id) === String(viewId));
        if (!view) {
            return;
        }
        currentPipelineViewId = view.id;
        currentPipelineViewEnvId = view.envId;
        localStorage.setItem(PIPELINE_VIEW_STORAGE_KEY, String(view.id));
    }
    pipelineListPage = 1;
    renderPipelineViewTabs();
    if (!currentPipelineJobId) {
        renderPipelineListPage();
    }
}
window.selectPipelineView = selectPipelineView;

function renderPipelineViewTabs() {
    const tabs = document.getElementById('pipelineViewTabs');
    const toolbar = document.getElementById('pipelineListToolbar');
    if (!tabs) return;
    if (currentPipelineJobId) {
        if (toolbar) toolbar.style.display = 'none';
        return;
    }
    if (toolbar) toolbar.style.display = 'flex';
    const manageViews = canManagePipelineViews();
    const manageBtn = document.getElementById('pipelineViewManageBtn');
    if (manageBtn) manageBtn.hidden = !manageViews;
    const allActive = currentPipelineViewId == null && manageViews ? ' active' : '';
    let html = '';
    pipelineViewCache.forEach(view => {
        const active = String(currentPipelineViewId) === String(view.id) ? ' active' : '';
        const dragAttrs = manageViews ? 'draggable="true"' : '';
        const dragClass = manageViews ? ' draggable-tab' : '';
        const title = view.envName
            ? (`${t('pipeline.view.linkedEnv')}: ${view.envName}${manageViews ? ' · ' + t('pipeline.view.dragHint') : ''}`)
            : (view.name + (manageViews ? ' · ' + t('pipeline.view.dragHint') : ''));
        html += `
            <button type="button" class="pipeline-view-tab${dragClass}${active}"
                data-view-id="${view.id}"
                ${dragAttrs}
                onclick="window.selectPipelineView(${view.id})"
                title="${escapeHtml(title)}">
                ${manageViews ? '<span class="pipeline-view-tab-grip" aria-hidden="true">⋮⋮</span>' : ''}
                <span>${escapeHtml(view.name)}</span>
            </button>
        `;
    });
    if (manageViews) {
        html += `
            <button type="button" class="pipeline-view-tab${allActive}" onclick="window.selectPipelineView('all')">
                ${t('common.all')}
            </button>
        `;
    }
    if (!pipelineViewCache.length && manageViews) {
        html += `
            <span class="pipeline-view-empty">${escapeHtml(t('pipeline.view.emptyTabs'))}
                <button type="button" class="link-btn" onclick="window.showCreatePipelineViewModal()">${escapeHtml(t('pipeline.view.add'))}</button>
            </span>
        `;
    }
    if (!pipelineViewCache.length && !manageViews) {
        html = `<div style="padding:8px 4px;color:#9ca3af;font-size:13px;">${t('pipeline.view.noneShort')}</div>`;
    }
    tabs.innerHTML = html;
    if (manageViews) {
        bindPipelineViewTabDragDrop(tabs);
    }
}

/**
 * 拖动调整顺序（视图标签页、任务列表共用）。
 * - itemSelector：可拖动的元素；idAttr：元素上标识它的属性名
 * - handleSelector：只有按住这个手柄才能拖（不传则整个元素可拖），避免影响点击和选中文字
 * - onMove(sourceId, targetId)：松手时调用；往下拖放在目标之后、往上拖放在目标之前
 * 拖动过程中 container.dataset.reordering 为 'true'，轮询刷新据此暂停。
 */
function bindDragReorder(container, options) {
    const { itemSelector, idAttr, handleSelector, onMove } = options;
    if (!container || container.dataset.dragBound === 'true') {
        return;
    }
    container.dataset.dragBound = 'true';
    let dragId = null;
    const itemOf = (event) => {
        const el = event.target && event.target.closest ? event.target.closest(itemSelector) : null;
        return el && container.contains(el) ? el : null;
    };
    const clearOver = (except) => {
        container.querySelectorAll('.drag-over').forEach(el => {
            if (el !== except) {
                el.classList.remove('drag-over', 'drag-over-before', 'drag-over-after');
            }
        });
    };
    const isBefore = (a, b) => !!(a.compareDocumentPosition(b) & Node.DOCUMENT_POSITION_FOLLOWING);

    if (handleSelector) {
        container.addEventListener('mousedown', (event) => {
            const handle = event.target.closest(handleSelector);
            const item = handle ? itemOf(event) : null;
            if (item) {
                item.setAttribute('draggable', 'true');
            }
        });
        container.addEventListener('mouseup', (event) => {
            const item = itemOf(event);
            if (item && dragId == null) {
                item.removeAttribute('draggable');
            }
        });
    }

    container.addEventListener('dragstart', (event) => {
        const item = itemOf(event);
        if (!item || (handleSelector && item.getAttribute('draggable') !== 'true')) {
            return;
        }
        dragId = item.getAttribute(idAttr);
        container.dataset.reordering = 'true';
        item.classList.add('dragging');
        event.dataTransfer.effectAllowed = 'move';
        event.dataTransfer.setData('text/plain', dragId);
    });

    container.addEventListener('dragend', (event) => {
        const item = itemOf(event);
        if (item) {
            item.classList.remove('dragging');
            if (handleSelector) {
                item.removeAttribute('draggable');
            }
        }
        dragId = null;
        delete container.dataset.reordering;
        clearOver(null);
    });

    container.addEventListener('dragover', (event) => {
        const item = itemOf(event);
        if (!item || dragId == null) {
            return;
        }
        event.preventDefault();
        event.dataTransfer.dropEffect = 'move';
        clearOver(item);
        const source = container.querySelector(`${itemSelector}[${idAttr}="${CSS.escape(dragId)}"]`);
        item.classList.add('drag-over');
        if (source && source !== item) {
            const after = isBefore(source, item);
            item.classList.toggle('drag-over-after', after);
            item.classList.toggle('drag-over-before', !after);
        }
    });

    container.addEventListener('dragleave', (event) => {
        const item = itemOf(event);
        if (item && !item.contains(event.relatedTarget)) {
            item.classList.remove('drag-over', 'drag-over-before', 'drag-over-after');
        }
    });

    container.addEventListener('drop', async (event) => {
        const item = itemOf(event);
        if (!item || dragId == null) {
            return;
        }
        event.preventDefault();
        item.classList.remove('drag-over', 'drag-over-before', 'drag-over-after');
        const sourceId = dragId;
        const targetId = item.getAttribute(idAttr);
        if (!targetId || targetId === sourceId) {
            return;
        }
        await onMove(sourceId, targetId);
    });
}

function bindPipelineViewTabDragDrop(container) {
    bindDragReorder(container, {
        itemSelector: '.pipeline-view-tab[data-view-id]',
        idAttr: 'data-view-id',
        onMove: reorderPipelineViews
    });
}

async function reorderPipelineViews(sourceId, targetId) {
    const sourceIndex = pipelineViewCache.findIndex(v => String(v.id) === String(sourceId));
    const targetIndex = pipelineViewCache.findIndex(v => String(v.id) === String(targetId));
    if (sourceIndex < 0 || targetIndex < 0 || sourceIndex === targetIndex) {
        return;
    }

    const next = pipelineViewCache.slice();
    const [moved] = next.splice(sourceIndex, 1);
    next.splice(targetIndex, 0, moved);
    pipelineViewCache = next;

    try {
        const response = await fetch('/api/pipeline-view/reorder', {
            method: 'PUT',
            headers: { 'Content-Type': 'application/json' },
            body: JSON.stringify(next.map(v => v.id))
        });
        if (!response.ok) {
            throw new Error(await handleApiError(response));
        }
        renderPipelineViewTabs();
    } catch (error) {
        console.error('Reorder pipeline views failed', error);
        await loadPipelineViews(true);
        renderPipelineViewTabs();
        notify((t('pipeline.view.reorderFailed') + ': ') + error.message);
    }
}

// ---- 管理视图：工作视图页签栏的「管理视图」打开的列表弹窗（原来的「视图管理」页面）
// 新建、编辑沿用原来的表单弹窗：表单替换列表弹窗，保存或取消后回到重新加载的列表；关掉列表弹窗后页签按最新视图刷新

/** 列表弹窗（或从它打开的新建、编辑表单）开着 */
let pipelineViewManagerOpen = false;

async function showPipelineViewManager() {
    if (!canManagePipelineViews() || typeof window.showModal !== 'function') return;
    pipelineViewManagerOpen = true;
    const content = `
        <div class="pipeline-view-manager-head">
            <p class="config-intro">${escapeHtml(t('pipeline.view.manageIntro'))}</p>
            <button type="button" class="btn-primary" id="addPipelineViewBtn" onclick="window.showCreatePipelineViewModal()">${escapeHtml(t('pipeline.view.add'))}</button>
        </div>
        <div class="table-container pipeline-view-manager-table">
            <table class="data-table">
                <thead>
                    <tr>
                        <th>${escapeHtml(t('pipeline.view.name'))}</th>
                        <th>${escapeHtml(t('pipeline.view.linkedEnv'))}</th>
                        <th class="col-wrap">${escapeHtml(t('pipeline.view.roles'))}</th>
                        <th class="col-wrap">${escapeHtml(t('common.description'))}</th>
                        <th class="col-actions">${escapeHtml(t('common.actions'))}</th>
                    </tr>
                </thead>
                <tbody id="pipelineViewList">
                    <tr><td colspan="5" style="text-align:center;padding:40px;color:var(--text-4);">${escapeHtml(t('common.loading'))}</td></tr>
                </tbody>
            </table>
        </div>
    `;
    window.showModal(escapeHtml(t('pipeline.view.manage')), content, null, { onClose: onPipelineViewManagerClosed });
    const views = await loadPipelineViews(true);
    renderPipelineViewsAdminList(views);
    renderPipelineViewTabs();
}
window.showPipelineViewManager = showPipelineViewManager;

function onPipelineViewManagerClosed() {
    pipelineViewManagerOpen = false;
    refreshPipelineViewsAfterManage();
}

/** 新建、编辑表单的弹窗选项：从列表弹窗打开的，关掉表单（保存或取消）后回到列表 */
function pipelineViewFormModalOptions() {
    return pipelineViewManagerOpen ? { onClose: showPipelineViewManager } : undefined;
}

/** 按最新的视图列表刷新页签；当前选中的视图没了时退回默认（上次选的或第一个视图），并刷新任务列表 */
async function refreshPipelineViewsAfterManage() {
    await loadPipelineViews(true);
    const gone = currentPipelineViewId != null
        && !pipelineViewCache.some(v => String(v.id) === String(currentPipelineViewId));
    if (gone) {
        currentPipelineViewId = null;
        currentPipelineViewEnvId = null;
        localStorage.removeItem(PIPELINE_VIEW_STORAGE_KEY);
        restoreSelectedPipelineView();
    }
    renderPipelineViewTabs();
    const section = document.getElementById('pipeline-section');
    if (gone && section && section.classList.contains('active') && !currentPipelineJobId) {
        await renderPipelineListPage();
    }
}

function renderPipelineViewsAdminList(views) {
    const list = document.getElementById('pipelineViewList');
    if (!list) return;
    if (!views || !views.length) {
        list.innerHTML = ('<tr><td colspan="5" style="text-align:center;padding:40px;color:var(--text-4);">' + t('pipeline.view.empty') + '</td></tr>');
        return;
    }
    list.innerHTML = views.map(view => {
        const roles = (view.roleNames && view.roleNames.length)
            ? view.roleNames.map(escapeHtml).join('、')
            : ('<span style="color:#9ca3af;">' + t('pipeline.view.adminOnly') + '</span>');
        return `
        <tr>
            <td>${escapeHtml(view.name || '-')}</td>
            <td>${escapeHtml(view.envName || (view.envId != null ? ('env-' + view.envId) : '-'))}</td>
            <td>${roles}</td>
            <td>${escapeHtml(view.description || '-')}</td>
            <td>
                ${renderRowActions(`<button class="btn-edit" onclick="window.showEditPipelineViewModal(${view.id})">${t('common.modify')}</button>`,
                    [{ label: t('common.delete'), fn: 'deletePipelineView', args: [view.id], tone: 'danger' }])}
            </td>
        </tr>`;
    }).join('');
}

async function loadPipelineEnvsForView() {
    try {
        const response = await fetch('/api/env/list');
        if (response.ok) {
            return await response.json() || [];
        }
    } catch (e) {
        console.warn('Load envs for pipeline view failed', e);
    }
    return [];
}

async function loadRolesForPipelineView() {
    try {
        const response = await fetch('/api/role/list');
        if (response.ok) {
            return await response.json() || [];
        }
    } catch (e) {
        console.warn('Load roles for pipeline view failed', e);
    }
    return [];
}

function renderPipelineViewRoleCheckboxes(roles, selectedIds) {
    const render = typeof window.renderCheckboxList === 'function'
        ? window.renderCheckboxList
        : null;
    if (render) {
        return render(roles, 'roleIds', selectedIds || [], r => escapeHtml(r.name || r.code || String(r.id)));
    }
    if (!roles || !roles.length) {
        return ('<div class="checkbox-list"><div class="checkbox-list-empty">' + t('pipeline.view.noRoles') + '</div></div>');
    }
    const selected = new Set((selectedIds || []).map(Number));
    return `<div class="checkbox-list">${roles.map(r => `
        <label class="checkbox-list-item">
            <input type="checkbox" name="roleIds" value="${r.id}" ${selected.has(Number(r.id)) ? 'checked' : ''}>
            <span>${escapeHtml(r.name || r.code || String(r.id))}</span>
        </label>`).join('')}</div>`;
}

function collectPipelineViewRoleIds(form) {
    if (typeof window.collectCheckedIds === 'function') {
        return window.collectCheckedIds(form, 'roleIds');
    }
    return Array.from(form.querySelectorAll('input[name="roleIds"]:checked'))
        .map(el => parseInt(el.value, 10))
        .filter(id => !Number.isNaN(id));
}

function renderPipelineViewEnvOptions(envs, selectedId) {
    let html = ('<option value="">' + t('common.selectEnv') + '</option>');
    (envs || []).forEach(env => {
        const selected = selectedId != null && String(selectedId) === String(env.id) ? ' selected' : '';
        html += `<option value="${env.id}"${selected}>${escapeHtml(env.name || ('env-' + env.id))}</option>`;
    });
    return html;
}

async function showCreatePipelineViewModal() {
    if (typeof window.showModal !== 'function') {
        notify(t('pipeline.msg.modalNotLoaded'));
        return;
    }
    const [envs, roles] = await Promise.all([loadPipelineEnvsForView(), loadRolesForPipelineView()]);
    if (!envs.length) {
        notify(t('pipeline.view.noEnv'));
        return;
    }
    const content = `
        <form id="createPipelineViewForm">
            <div class="form-item">
                <label>${t('pipeline.view.name')}${REQUIRED_MARK}</label>
                <input type="text" name="name" placeholder="${t('pipeline.view.namePlaceholder')}" required>
            </div>
            <div class="form-item">
                <label>${t('pipeline.view.linkedEnv')}${REQUIRED_MARK}</label>
                <select name="envId" required>${renderPipelineViewEnvOptions(envs)}</select>
                <small style="color:var(--text-3);">${t('pipeline.view.envHint')}</small>
            </div>
            <div class="form-item">
                <label>${t('pipeline.view.roles')}</label>
                ${renderPipelineViewRoleCheckboxes(roles, [])}
                <small style="color:var(--text-3);">${t('pipeline.view.rolesHint')}</small>
            </div>
            <div class="form-item">
                <label>${t('common.description')}</label>
                <textarea name="description" rows="2" placeholder="${t('pipeline.optional')}"></textarea>
            </div>
        </form>
    `;
    window.showModal(t('pipeline.view.createTitle'), content, async () => {
        const form = document.getElementById('createPipelineViewForm');
        if (!form) return;
        const name = (form.querySelector('[name="name"]').value || '').trim();
        const envId = form.querySelector('[name="envId"]').value;
        const description = (form.querySelector('[name="description"]').value || '').trim();
        const roleIds = collectPipelineViewRoleIds(form);
        if (!name) {
            notify(t('pipeline.view.nameRequired'));
            return;
        }
        if (!envId) {
            notify(t('pipeline.view.envRequired'));
            return;
        }
        try {
            const response = await fetch('/api/pipeline-view/create', {
                method: 'POST',
                headers: { 'Content-Type': 'application/json' },
                body: JSON.stringify({ name, envId: parseInt(envId, 10), description, status: 1, roleIds })
            });
            if (!response.ok) {
                throw new Error(await handleApiError(response));
            }
            const created = await response.json();
            window.closeModal();
            await loadPipelineViews(true);
            renderPipelineViewsAdminList(pipelineViewCache);
            renderPipelineViewTabs();
            if (document.getElementById('pipeline-section') &&
                document.getElementById('pipeline-section').classList.contains('active') &&
                !currentPipelineJobId) {
                selectPipelineView(created.id);
            }
        } catch (e) {
            notify((t('common.createFailed') + ': ') + e.message);
        }
    }, pipelineViewFormModalOptions());
}
window.showCreatePipelineViewModal = showCreatePipelineViewModal;

async function showEditPipelineViewModal(viewId) {
    if (typeof window.showModal !== 'function') {
        notify(t('pipeline.msg.modalNotLoaded'));
        return;
    }
    try {
        const [viewResp, envs, roles] = await Promise.all([
            fetch(`/api/pipeline-view/${viewId}`),
            loadPipelineEnvsForView(),
            loadRolesForPipelineView()
        ]);
        if (!viewResp.ok) {
            throw new Error(await handleApiError(viewResp));
        }
        const view = await viewResp.json();
        const content = `
            <form id="editPipelineViewForm">
                <div class="form-item">
                    <label>${t('pipeline.view.name')}${REQUIRED_MARK}</label>
                    <input type="text" name="name" value="${escapeHtml(view.name || '')}" required>
                </div>
                <div class="form-item">
                    <label>${t('pipeline.view.linkedEnv')}${REQUIRED_MARK}</label>
                    <select name="envId" required>${renderPipelineViewEnvOptions(envs, view.envId)}</select>
                </div>
                <div class="form-item">
                    <label>${t('pipeline.view.roles')}</label>
                    ${renderPipelineViewRoleCheckboxes(roles, view.roleIds || [])}
                    <small style="color:var(--text-3);">${t('pipeline.view.rolesHintShort')}</small>
                </div>
                <div class="form-item">
                    <label>${t('common.description')}</label>
                    <textarea name="description" rows="2">${escapeHtml(view.description || '')}</textarea>
                </div>
            </form>
        `;
        window.showModal(t('pipeline.view.editTitle'), content, async () => {
            const form = document.getElementById('editPipelineViewForm');
            if (!form) return;
            const name = (form.querySelector('[name="name"]').value || '').trim();
            const envId = form.querySelector('[name="envId"]').value;
            const description = (form.querySelector('[name="description"]').value || '').trim();
            const roleIds = collectPipelineViewRoleIds(form);
            if (!name || !envId) {
                notify(t('pipeline.view.nameEnvRequired'));
                return;
            }
            try {
                const response = await fetch(`/api/pipeline-view/${viewId}`, {
                    method: 'PUT',
                    headers: { 'Content-Type': 'application/json' },
                    body: JSON.stringify({ name, envId: parseInt(envId, 10), description, status: 1, roleIds })
                });
                if (!response.ok) {
                    throw new Error(await handleApiError(response));
                }
                window.closeModal();
                await loadPipelineViews(true);
                renderPipelineViewsAdminList(pipelineViewCache);
                if (String(currentPipelineViewId) === String(viewId)) {
                    selectPipelineView(viewId);
                } else {
                    renderPipelineViewTabs();
                }
            } catch (e) {
                notify((t('common.updatedFailed') + ': ') + e.message);
            }
        }, pipelineViewFormModalOptions());
    } catch (e) {
        notify((t('common.loadFailed') + ': ') + e.message);
    }
}
window.showEditPipelineViewModal = showEditPipelineViewModal;

async function deletePipelineView(viewId) {
    if (!await confirmDialog(t('pipeline.view.deleteConfirm'))) {
        return;
    }
    try {
        const response = await fetch(`/api/pipeline-view/${viewId}`, { method: 'DELETE' });
        if (!response.ok) {
            throw new Error(await handleApiError(response));
        }
        if (String(currentPipelineViewId) === String(viewId)) {
            currentPipelineViewId = null;
            currentPipelineViewEnvId = null;
            localStorage.removeItem(PIPELINE_VIEW_STORAGE_KEY);
        }
        await loadPipelineViews(true);
        if (currentPipelineViewId == null) {
            // 删掉的是当前选中的视图：退回默认（第一个视图，没有视图时是「全部」）
            restoreSelectedPipelineView();
        }
        renderPipelineViewsAdminList(pipelineViewCache);
        renderPipelineViewTabs();
        if (!currentPipelineJobId) {
            await renderPipelineListPage();
        }
    } catch (e) {
        notify((t('common.deleteFailed') + ': ') + e.message, 'error');
    }
}
window.deletePipelineView = deletePipelineView;

async function refreshPipelineView() {
    if (currentPipelineJobId) {
        await loadPipelineStageView(currentPipelineJobId, pipelineStageViewPage);
    } else {
        await loadPipelineJobsView();
    }
}
window.refreshPipelineView = refreshPipelineView;

/**
 * 详情页标题下的面包屑：工作视图 › <服务> · <环境>；view 为空时隐藏。
 * 页面标题（h2）始终是菜单名，不随详情变化。
 */
function setPipelineBreadcrumb(view) {
    const nav = document.getElementById('pipelineBreadcrumb');
    if (!nav) return;
    nav.textContent = '';
    if (!view) {
        nav.style.display = 'none';
        return;
    }
    const back = document.createElement('a');
    back.href = '/pipeline';
    back.className = 'page-breadcrumb-link';
    back.textContent = t('menu.pipeline');
    back.addEventListener('click', (event) => {
        event.preventDefault();
        loadPipelineJobsView();
    });
    const sep = document.createElement('span');
    sep.className = 'page-breadcrumb-sep';
    sep.textContent = '›';
    const current = document.createElement('span');
    current.className = 'page-breadcrumb-current';
    current.textContent = [view.serviceName, view.envName].filter(Boolean).join(' · ') || view.jobName || '-';
    nav.appendChild(back);
    nav.appendChild(sep);
    nav.appendChild(current);
    nav.style.display = '';
}

function setPipelineSectionMode(mode) {
    const createBtn = document.getElementById('pipelineCreateBtn');
    const headerRefreshBtn = document.getElementById('pipelineHeaderRefreshBtn');
    const detailRefreshBtn = document.getElementById('pipelineDetailRefreshBtn');
    const backToListBtn = document.getElementById('pipelineBackToListBtn');
    const listToolbar = document.getElementById('pipelineListToolbar');
    const manageBtn = document.getElementById('pipelineViewManageBtn');

    const isDetail = mode === 'detail';
    if (!isDetail) setPipelineBreadcrumb(null);
    if (createBtn) createBtn.style.display = (isDetail || !hasPermission('pipeline:run')) ? 'none' : '';
    if (headerRefreshBtn) headerRefreshBtn.style.display = isDetail ? 'none' : '';
    if (detailRefreshBtn) detailRefreshBtn.style.display = isDetail ? '' : 'none';
    if (backToListBtn) backToListBtn.style.display = isDetail ? '' : 'none';
    if (listToolbar) listToolbar.style.display = isDetail ? 'none' : 'flex';
    // 不用 data-permission：applyPermissionUI 会把它重新显示出来，详情页里不该有
    if (manageBtn) manageBtn.hidden = isDetail || !canManagePipelineViews();
}

/**
 * 深链 /pipeline?job=<jobId>（通知卡片「查看详情」、站内信）：取出 job 参数后从地址栏去掉，
 * 刷新或之后切页面不会再次打开。站内信在同一页面里跳转时通过 window.opsflowPendingPipelineJobId 传入。
 */
function takePipelineDeepLinkJobId() {
    let jobId = parseInt(window.opsflowPendingPipelineJobId, 10);
    window.opsflowPendingPipelineJobId = null;
    try {
        const url = new URL(window.location.href);
        const fromUrl = parseInt(url.searchParams.get('job'), 10);
        if (url.searchParams.has('job')) {
            url.searchParams.delete('job');
            history.replaceState(history.state, '', url.pathname + (url.search || '') + url.hash);
        }
        if (!(jobId > 0) && fromUrl > 0) {
            jobId = fromUrl;
        }
    } catch (e) {
        /* 地址解析失败时忽略深链 */
    }
    return jobId > 0 ? jobId : null;
}

/**
 * 统计页等在同一页面里跳到指定视图：通过 window.opsflowPendingPipelineViewId 传入，视图列表加载完后取用一次。
 * 不用固定延时，视图列表加载慢时也能选中；视图不存在或没有权限时忽略，按上次选择显示。
 */
function takePendingPipelineView() {
    const viewId = window.opsflowPendingPipelineViewId;
    window.opsflowPendingPipelineViewId = null;
    if (viewId == null || viewId === '') return;
    const view = pipelineViewCache.find(v => String(v.id) === String(viewId));
    if (!view) return;
    currentPipelineViewId = view.id;
    currentPipelineViewEnvId = view.envId;
    localStorage.setItem(PIPELINE_VIEW_STORAGE_KEY, String(view.id));
    pipelineListPage = 1;
}

async function loadPipelineJobsView() {
    const deepLinkJobId = takePipelineDeepLinkJobId();
    if (deepLinkJobId) {
        await loadPipelineViews(true);
        takePendingPipelineView();
        await showPipelineDetail(deepLinkJobId, { focusBuild: true });
        return;
    }
    currentPipelineJobId = null;
    pipelineListRenderToken += 1;
    stopPipelinePolling();
    stopPipelineListPolling();
    setPipelineSectionMode('list');
    await loadPipelineViews(true);
    restoreSelectedPipelineView();
    takePendingPipelineView();
    renderPipelineViewTabs();
    // 从旧地址 /pipeline-views、/pipeline-config#pipeline-view 进来：有权限的直接打开「管理视图」
    if (typeof takeSectionIntent === 'function' && takeSectionIntent('pipeline') === 'manage-views' && canManagePipelineViews()) {
        showPipelineViewManager();
    }
    await renderPipelineListPage();
}
window.loadPipelineJobsView = loadPipelineJobsView;

async function renderPipelineListPage() {
    const container = document.getElementById('pipelineJobsView');
    if (!container) return;

    if (!canManagePipelineViews() && (!pipelineViewCache || !pipelineViewCache.length)) {
        container.innerHTML = `
            <div style="padding: 48px; text-align: center; color: #6b7280;">
                <div style="font-size:15px;margin-bottom:8px;">${t('pipeline.view.none')}</div>
                <div style="font-size:13px;">${t('pipeline.view.noneHint')}</div>
            </div>`;
        return;
    }

    container.innerHTML = `
        <div style="padding: 40px; text-align: center; color: var(--text-4);">${t('pipeline.list.loading')}</div>
    `;

    try {
        let data = await fetchCurrentPipelineListPage();
        // 切换项目或删除 Job 后当前页可能已不存在，退回最后一页
        if (data && data.total > 0 && !(data.items || []).length && pipelineListPage > 1) {
            pipelineListPage = Math.max(data.totalPages || 1, 1);
            data = await fetchCurrentPipelineListPage();
        }
        renderPipelineJobsTable(data, container);
    } catch (error) {
        console.error('Load pipeline jobs error:', error);
        container.innerHTML = `<div style="padding: 40px; text-align: center; color: #dc2626;">${t('common.loadFailed')}: ${escapeHtml(error.message)}</div>`;
    }
}

function isPipelineModalOpen() {
    const container = document.getElementById('modalContainer');
    return !!(container && container.querySelector('.modal-overlay'));
}

function bindPipelineJobsViewDelegation() {
    const container = document.getElementById('pipelineJobsView');
    if (!container || container.dataset.pipelineClickBound === 'true') {
        return;
    }
    container.addEventListener('click', (event) => {
        const detailEl = event.target.closest('[data-pipeline-action="detail"]');
        if (detailEl) {
            event.preventDefault();
            const jobId = parseInt(detailEl.getAttribute('data-job-id'), 10);
            if (jobId) {
                showPipelineDetail(jobId);
            }
            return;
        }
        const stageEl = event.target.closest('[data-pipeline-action="stage-log"]');
        if (stageEl) {
            event.preventDefault();
            event.stopPropagation();
            const jobId = stageEl.getAttribute('data-job-id');
            const stageId = stageEl.getAttribute('data-stage-id');
            const stageName = stageEl.getAttribute('data-stage-name') || t('pipeline.stage.fallback');
            const row = stageEl.closest('tr[data-job-id]');
            if (jobId && stageId) {
                showPipelineStageLog(jobId, stageId, stageName, row ? row.getAttribute('data-job-id') : null);
            }
        }
    });
    container.dataset.pipelineClickBound = 'true';
}

function renderMiniStagesForJob(job) {
    const stages = job.latestStages || [];
    const buildId = job.latestBuildId || job.id;
    if (!stages.length) {
        return `<span class="pipeline-mini-empty">${t('pipeline.build.none')}</span>`;
    }
    return `
        <div class="pipeline-mini-stages">
            <span class="pipeline-mini-status"
                  title="${t('pipeline.build.label')} ${escapeHtml(job.jobNumber || buildId)} · ${escapeHtml(job.lastDurationText || '-')}">
                ${job.queued
                    ? `<span class="pipeline-queued-badge" title="${t('pipeline.build.queuedHint')}">${t('pipeline.build.queued', { position: escapeHtml(job.queuePosition) })}</span>`
                    : getStatusIcon(job.status, job.building)}
            </span>
            ${stages.map(stage => `
                <div class="pipeline-mini-stage"
                     title="${escapeHtml(stage.name || '')} · ${escapeHtml(stage.durationText || '-')}${escapeHtml(pipelineStageReportTitleSuffix(stage))}"
                     data-pipeline-action="stage-log"
                     data-job-id="${escapeHtml(buildId)}"
                     data-stage-id="${escapeHtml(stage.id)}"
                     data-stage-name="${escapeHtml(stage.name || t('pipeline.stage.fallback'))}"
                     style="background:${/* html-safe: 只返回固定色值 */ getStageBg(stage.status)};">
                    <div class="pipeline-mini-stage-name">${escapeHtml(stage.name || t('pipeline.stage.fallback'))}</div>
                    <div class="pipeline-mini-stage-icon">${getStageStatusIcon(stage.status)}</div>
                </div>
            `).join('')}
        </div>
    `;
}

/** 仓库地址只显示 host/路径。工作视图列表已不再输出仓库行（完整地址和服务名一起放在服务名的 title 里），函数保留给二次开发使用。 */
function shortenGitRepo(repo) {
    return String(repo || '')
        .replace(/^[a-z][a-z0-9+.-]*:\/\//i, '')
        .replace(/^git@/i, '')
        .replace(/\.git$/i, '');
}

/** 工作视图列表「服务」列显示的名字 */
function pipelineJobServiceName(job) {
    return job.serviceName || job.taskName || job.name || '-';
}

function renderPipelineCreatorCell(job) {
    const name = job.creatorName ? escapeHtml(job.creatorName) : '-';
    return `<td class="pipeline-col-creator" title="${name}">${name}</td>`;
}

function renderPipelineListFooter(pageData) {
    const total = pageData?.total || 0;
    const page = pageData?.page || pipelineListPage;
    const totalPages = pageData?.totalPages || 1;
    return `
        <div class="pipeline-list-footer">
            ${renderPageSizeSelect(getPipelineListPageSize(), 'window.changePipelineListPageSize', PIPELINE_PAGE_SIZE_OPTIONS)}
            ${renderPaginationBar(page, totalPages, total, 'window.gotoPipelineListPage')}
        </div>
    `;
}

function renderPipelineJobsTable(pageData, container) {
    const jobs = pageData?.items || [];
    const currentView = pipelineViewCache.find(v => String(v.id) === String(currentPipelineViewId));
    const viewHint = currentView
        ? t('pipeline.view.current', { name: escapeHtml(currentView.name), env: escapeHtml(currentView.envName || '-') })
        : t('pipeline.view.currentAll');

    if (!jobs.length) {
        const searching = !!getPipelineJobSearchKeyword();
        container.innerHTML = `
            <div style="padding: 40px; text-align: center; color: var(--text-4);">
                <p>${viewHint}</p>
                <p style="margin-top:12px;">${searching ? t('pipeline.list.emptyFiltered') : t('pipeline.list.empty')}</p>
                <p style="font-size: 13px; margin-top: 8px;">${
                    searching
                        ? t('pipeline.list.emptyFilteredHint')
                        : (canPipeline('pipeline:run') ? t('pipeline.list.emptyHintCreate') : t('pipeline.list.emptyHint'))
                }</p>
            </div>
        `;
        return;
    }

    container.innerHTML = `
        <div class="pipeline-jobs-table">
            <div style="font-size: 13px; color: #6b7280; margin-bottom: 10px;">${viewHint} · ${t('pipeline.list.clickHint')}</div>
            <div class="table-container">
            <table class="pipeline-table data-table">
                <thead>
                    <tr>
                        <th class="pipeline-col-drag" aria-label="${escapeHtml(t('pipeline.list.dragHint'))}"></th>
                        <th style="width:52px;">${t('pipeline.col.env')}</th>
                        <th class="pipeline-col-service">${t('pipeline.col.service')}</th>
                        <th style="width:120px;">${t('pipeline.col.ref')}</th>
                        <th class="pipeline-col-stages">${t('pipeline.col.lastBuild')}</th>
                        <th style="width:68px;">${t('pipeline.col.user')}</th>
                        <th class="pipeline-col-actions">${t('common.actions')}</th>
                    </tr>
                </thead>
                <tbody>
                    ${jobs.map(job => `
                        <tr data-job-id="${job.id}">
                            <td class="pipeline-col-drag"><span class="pipeline-drag-handle" title="${escapeHtml(t('pipeline.list.dragHint'))}" aria-hidden="true">⋮⋮</span></td>
                            <td class="pipeline-col-env">${escapeHtml(job.envName || '-')}</td>
                            <td class="pipeline-col-service">
                                <a href="javascript:void(0)" class="pipeline-service-link" data-pipeline-action="detail" data-job-id="${job.id}" title="${escapeHtml([pipelineJobServiceName(job), job.gitRepo].filter(Boolean).join('\n'))}">
                                    ${escapeHtml(pipelineJobServiceName(job))}
                                </a>
                            </td>
                            ${renderPipelineGitRefCell(job)}
                            <td class="pipeline-col-stages">${renderMiniStagesForJob(job)}</td>
                            ${renderPipelineCreatorCell(job)}
                            <td class="pipeline-col-actions">
                                ${renderRowActions(`
                                    ${canPipeline('pipeline:run') ? `<button class="btn-primary btn-run" onclick="window.triggerPipelineBuild(${/* html-safe: 数字 ID */ resolvePipelineRunJobId(job)}, ${job.id})" ${isPipelineRunDisabled(job) ? 'disabled' : ''} title="${escapeHtml(getPipelineRunButtonTitle(job) || (job.managedJob ? t('pipeline.run.retryManaged') : ''))}">${escapeHtml(getPipelineRunButtonLabel(job))}</button>` : ''}
                                    ${hasRollbackPermissionFor(job) ? `<button class="btn-secondary btn-rollback" onclick="window.showPipelineRollbackModal(${/* html-safe: 数字 ID */ resolvePipelineRunJobId(job)}, ${job.id})" ${canRollbackPipelineJob(job) ? '' : 'disabled'} title="${escapeHtml(getPipelineRollbackButtonTitle(job))}">${t('pipeline.rollback.button')}</button>` : ''}
                                    ${canPipeline('pipeline:edit') ? `<button class="btn-edit" onclick="window.showEditPipelineTaskModal(${job.id})" ${pipelineRowControlState(job).editDisabled ? "disabled" : ""} title="${job.operable === false ? t('pipeline.msg.notOperable') : ""}">${t('common.edit')}</button>` : ''}
                                `, pipelineRowMenuItems(job), { className: 'pipeline-job-actions' })}
                            </td>
                        </tr>
                    `).join('')}
                </tbody>
            </table>
            </div>
            ${renderPipelineListFooter(pageData)}
        </div>
    `;

    bindPipelineJobsViewDelegation();
    bindPipelineListGitRefDelegation();
    bindPipelineTaskDragReorder(container);
    bindOverflowHints(container);
    initPipelineListGitRefCells(jobs);

    if (jobs.some(j => j.building)) {
        startPipelineListPolling();
    } else {
        // 如果是用户刚点击了 Run 的“强制轮询”场景，
        // 前端可能在 Job 标记 building 之前就渲染了一次旧数据，
        // 这时不应该立刻停掉轮询，否则“看不到任何反应”会更明显。
        if (!pipelineListForcePollingJobId) {
            stopPipelineListPolling();
        }
    }
}

function bindPipelineTaskDragReorder(container) {
    bindDragReorder(container, {
        itemSelector: '.pipeline-table tbody tr[data-job-id]',
        idAttr: 'data-job-id',
        handleSelector: '.pipeline-drag-handle',
        onMove: reorderPipelineTasks
    });
}

/** 拖动调整任务顺序（只影响自己看到的顺序）：先在页面上移过去，再保存；保存后按服务端顺序重新加载当前页 */
async function reorderPipelineTasks(sourceId, targetId) {
    const container = document.getElementById('pipelineJobsView');
    const tbody = container ? container.querySelector('.pipeline-table tbody') : null;
    const source = tbody ? tbody.querySelector(`tr[data-job-id="${CSS.escape(String(sourceId))}"]`) : null;
    const target = tbody ? tbody.querySelector(`tr[data-job-id="${CSS.escape(String(targetId))}"]`) : null;
    if (source && target) {
        const after = !!(source.compareDocumentPosition(target) & Node.DOCUMENT_POSITION_FOLLOWING);
        tbody.insertBefore(source, after ? target.nextSibling : target);
    }
    try {
        const response = await fetch('/api/pipeline-run/task-order/reorder', {
            method: 'PUT',
            headers: { 'Content-Type': 'application/json' },
            body: JSON.stringify({ sourceId: Number(sourceId), targetId: Number(targetId) })
        });
        if (!response.ok) {
            throw new Error(await handleApiError(response));
        }
    } catch (error) {
        console.error('Reorder pipeline tasks failed', error);
        notify((t('pipeline.list.reorderFailed') + ': ') + error.message);
    }
    await renderPipelineListPage();
}

/**
 * 轮询时尽量只更新阶段列和 Run 按钮，避免整表重绘打断点击。
 */
function patchPipelineJobsTable(pageData, container) {
    const tbody = container.querySelector('.pipeline-table tbody');
    if (!tbody) {
        renderPipelineJobsTable(pageData, container);
        return;
    }
    const jobs = pageData?.items || [];
    const existingIds = Array.from(tbody.querySelectorAll('tr[data-job-id]'))
        .map(tr => tr.getAttribute('data-job-id'));
    const newIds = jobs.map(j => String(j.id));
    if (existingIds.join(',') !== newIds.join(',')) {
        renderPipelineJobsTable(pageData, container);
        return;
    }
    jobs.forEach(job => {
        const tr = tbody.querySelector(`tr[data-job-id="${job.id}"]`);
        if (!tr) return;
        const stagesTd = tr.querySelector('.pipeline-col-stages');
        if (stagesTd) {
            stagesTd.innerHTML = renderMiniStagesForJob(job);
            bindOverflowHints(stagesTd);
        }
        const runBtn = tr.querySelector('.btn-run');
        if (runBtn) {
            runBtn.disabled = isPipelineRunDisabled(job);
            runBtn.textContent = getPipelineRunButtonLabel(job);
            const title = getPipelineRunButtonTitle(job) || (job.managedJob ? t('pipeline.run.retryManaged') : '');
            if (title) {
                runBtn.title = title;
            } else {
                runBtn.removeAttribute('title');
            }
        }
        const rollbackBtn = tr.querySelector('.btn-rollback');
        if (rollbackBtn) {
            rollbackBtn.disabled = !canRollbackPipelineJob(job);
        }
        const state = pipelineRowControlState(job);
        const editBtn = tr.querySelector('.btn-edit');
        if (editBtn) editBtn.disabled = state.editDisabled;
        // 删除在「更多」菜单里：更新菜单项（下次打开时生效）
        setRowActionMenuItems(tr.querySelector('.pipeline-col-actions .row-more'), pipelineRowMenuItems(job));
        const refCell = tr.querySelector('.pipeline-git-ref-cell[data-editable]');
        const nextEditable = String(state.refEditable);
        // 只在可编辑状态变化时改下拉，不打断正在加载分支或保存中的下拉
        if (refCell && refCell.getAttribute('data-editable') !== nextEditable) {
            refCell.setAttribute('data-editable', nextEditable);
            const refSelect = refCell.querySelector('.pipeline-list-git-ref');
            if (refSelect) refSelect.disabled = !state.refEditable;
        }
    });
}

let pipelineListPollTimer = null;
let pipelineListPollTick = null;
let pipelineListForcePollingJobId = null;
let pipelineListForcePollingJobStarted = false;
let pipelineListForcePollingStartAt = 0;
const PIPELINE_LIST_FORCE_POLLING_MAX_MS = 2 * 60 * 1000;

function startPipelineListPolling() {
    if (pipelineListPollTimer) {
        clearInterval(pipelineListPollTimer);
        pipelineListPollTimer = null;
    }
    const intervalMs = pipelineListForcePollingJobId ? 1000 : 3000;
    const tick = async () => {
        // 页面不可见时不请求，切回来由 onPageVisible 立刻补刷
        if (document.hidden) return;
        if (currentPipelineJobId) return;
        const container = document.getElementById('pipelineJobsView');
        if (!container) {
            stopPipelineListPolling();
            return;
        }
        const renderToken = pipelineListRenderToken;
        try {
            const data = await fetchCurrentPipelineListPage();
            // 点击服务名称进入详情后，丢弃过期的列表渲染
            if (renderToken !== pipelineListRenderToken || currentPipelineJobId) {
                return;
            }
            if (pipelineListForcePollingJobId) {
                // 超时兜底：避免某些情况下无法再触发 stop
                if (Date.now() - pipelineListForcePollingStartAt > PIPELINE_LIST_FORCE_POLLING_MAX_MS) {
                    pipelineListForcePollingJobId = null;
                    pipelineListForcePollingJobStarted = false;
                    stopPipelineListPolling();
                    return;
                }

                const targetJob = (data?.items || []).find(j => String(j.id) === String(pipelineListForcePollingJobId));
                if (targetJob) {
                    if (targetJob.building) {
                        pipelineListForcePollingJobStarted = true;
                    } else if (pipelineListForcePollingJobStarted) {
                        // 该 Job 已从 building 状态退出，结束强制轮询
                        pipelineListForcePollingJobId = null;
                        pipelineListForcePollingJobStarted = false;
                        stopPipelineListPolling();
                    }
                }
            }
            if (renderToken !== pipelineListRenderToken || currentPipelineJobId) {
                return;
            }
            // 拖动调整顺序时不刷新，避免重绘打断拖动
            if (container.dataset.reordering === 'true') {
                return;
            }
            patchPipelineJobsTable(data, container);
        } catch (e) {
            console.warn('Pipeline list polling failed', e);
        }
    };
    tick();
    pipelineListPollTick = tick;
    pipelineListPollTimer = setInterval(tick, intervalMs);
}

function stopPipelineListPolling() {
    if (pipelineListPollTimer) {
        clearInterval(pipelineListPollTimer);
        pipelineListPollTimer = null;
    }
    // 停止轮询就清掉强制轮询状态，避免切换页面后残留逻辑。
    pipelineListForcePollingJobId = null;
    pipelineListForcePollingJobStarted = false;
    pipelineListForcePollingStartAt = 0;
}

/**
 * 打开流水线详情。jobId 是任务里任意一次构建的 ID。
 * options.focusBuild 为 true 时（深链）把 jobId 这次构建标为「当前」并翻到它所在的页；
 * 不传时按原来的规则高亮运行中或最新的构建。
 */
async function showPipelineDetail(jobId, options) {
    const focusBuild = !!(options && options.focusBuild);
    const isNewTask = currentPipelineJobId !== jobId || focusBuild;
    currentPipelineJobId = jobId;
    pipelineDetailFocusJobId = focusBuild ? jobId : null;
    pipelineListRenderToken += 1;
    stopPipelineListPolling();
    if (isNewTask) {
        // 0 表示让后端翻到深链那次构建所在的页
        pipelineStageViewPage = focusBuild ? 0 : 1;
    }
    const container = document.getElementById('pipelineJobsView');
    if (!container) return;

    setPipelineSectionMode('detail');
    bindPipelineJobsViewDelegation();

    container.innerHTML = `
        <div id="pipelineStageViewContainer" style="background: #fff; padding: 20px; border-radius: 6px; border: 1px solid #e5e7eb;">
            <div style="padding: 40px; text-align: center; color: var(--text-4);">${t('pipeline.stage.loading')}</div>
        </div>
    `;

    await loadPipelineStageView(jobId, pipelineStageViewPage);
    startPipelinePolling();
}
window.showPipelineDetail = showPipelineDetail;
window.showPipelineView = showPipelineDetail;

async function fetchPipelineStageView(jobId, page, pageSize, focusJobId) {
    const focus = focusJobId ? `&focus=${encodeURIComponent(focusJobId)}` : '';
    const response = await fetch(`/api/pipeline-run/${jobId}/stage-view?page=${page}&pageSize=${pageSize}${focus}`);
    if (!response.ok) {
        throw new Error(await handleApiError(response));
    }
    return response.json();
}

async function loadPipelineStageView(jobId, page, options) {
    const box = document.getElementById('pipelineStageViewContainer');
    if (!box) return;

    const pageSize = getPipelinePageSize();
    pipelineStageViewPage = page === 0 && pipelineDetailFocusJobId ? 0 : (page || 1);
    const renderToken = ++pipelineStageRenderToken;
    const fromPoll = !!(options && options.fromPoll);

    try {
        const view = await fetchPipelineStageView(jobId, pipelineStageViewPage, pageSize, pipelineDetailFocusJobId);
        if (renderToken !== pipelineStageRenderToken) {
            return null;
        }
        if (String(currentPipelineJobId) !== String(jobId)) {
            return null;
        }
        // 深链首次加载由后端定位页码，之后翻页、轮询都用这个页码
        pipelineStageViewPage = view.currentPage || 1;
        // 轮询期间若日志弹窗打开，跳过整页重绘，避免点不到阶段卡片
        if (fromPoll && isPipelineModalOpen()) {
            return view;
        }
        currentPipelineJobId = jobId;
        setPipelineBreadcrumb(view);
        box.innerHTML = renderPipelineStageViewHtml(view);
        fitPipelineStageLabels(box);
        bindPipelineStageLabelResize();
        return view;
    } catch (error) {
        if (renderToken !== pipelineStageRenderToken) {
            return null;
        }
        box.innerHTML = `<div style="padding: 40px; text-align: center; color: #dc2626;">${t('common.loadFailed')}: ${escapeHtml(error.message)}</div>`;
        return null;
    }
}

function renderPipelineStageViewHtml(view) {
    const page = view.currentPage || 1;
    const pageSize = view.pageSize || getPipelinePageSize();
    const total = view.totalBuilds || 0;
    const totalPages = view.totalPages || 1;
    const highlightId = view.highlightJobId;
    const builds = view.buildHistory || [];

    const buildsHtml = builds.length ? builds.map(build => {
        const isHighlight = String(build.jobId) === String(highlightId);
        const stages = build.stages || [];
        const stagesHtml = stages.length
            ? renderPipelineStageBar(build)
            : ('<div class="pipeline-build-stages-empty">' + t('pipeline.stage.none') + '</div>');

        return `
            <div class="pipeline-build-card${isHighlight ? ' pipeline-build-card--highlight' : ''}" data-job-id="${build.jobId}">
                <div class="pipeline-build-header">
                    <div class="pipeline-build-title" onclick="window.focusPipelineBuild(${build.jobId})">
                        #${escapeHtml(build.jobNumber || build.jobId)}
                        ${isHighlight ? ('<span class="pipeline-build-current-tag">' + t('pipeline.build.current') + '</span>') : ''}
                        ${build.retryCount > 0 ? ('<span class="pipeline-build-retry-tag">' + t('pipeline.retry.count', { n: Number(build.retryCount) }) + '</span>') : ''}
                    </div>
                    <div class="pipeline-build-meta">${escapeHtml(build.buildTimeText || '-')}</div>
                    <div class="pipeline-build-meta">${escapeHtml(build.totalDurationText || '-')}</div>
                    <div class="pipeline-build-nodes"
                         title="${t('pipeline.build.ciNode')}: ${escapeHtml(build.buildNodeDisplay || t('pipeline.build.localhost'))} / ${t('pipeline.build.cdNode')}: ${escapeHtml(build.deployNodeDisplay || t('pipeline.build.localhost'))}">
                        <span class="pipeline-build-node-label">${t('pipeline.build.ciNode')}:</span> ${escapeHtml(build.buildNodeDisplay || t('pipeline.build.localhost'))}
                        <span class="pipeline-build-node-sep">/</span>
                        <span class="pipeline-build-node-label">${t('pipeline.build.cdNode')}:</span> ${escapeHtml(build.deployNodeDisplay || t('pipeline.build.localhost'))}
                    </div>
                    <div class="pipeline-build-creator" title="${escapeHtml(build.creatorName || '-')}">
                        ${escapeHtml(build.creatorName || '-')}
                    </div>
                    <div class="pipeline-build-status">${getStatusIcon(build.status, build.building)}</div>
                </div>
                ${stagesHtml}
            </div>
        `;
    }).join('') : ('<div class="pipeline-build-empty">' + t('pipeline.build.historyEmpty') + '</div>');

    return `
        <div class="pipeline-view">
            <div class="pipeline-view-summary">
                <div class="pipeline-view-summary-main">
                    ${escapeHtml(view.taskName || view.jobName || t('pipeline.job.fallback'))}
                    · ${escapeHtml(view.serviceName || '-')} / ${escapeHtml(view.envName || '-')} / ${escapeHtml(view.branch || '-')}
                    · ${escapeHtml(view.pipelineTemplateName || '-')}
                </div>
            </div>

            <div class="pipeline-build-history">
                <div class="pipeline-build-history-header">
                    <h4>${t('pipeline.build.history')}</h4>
                    ${renderPageSizeSelect(pageSize, 'window.changePipelineStageViewPageSize', PIPELINE_PAGE_SIZE_OPTIONS)}
                </div>
                <div class="pipeline-build-list">
                    ${buildsHtml}
                </div>
                ${renderPaginationBar(page, totalPages, total, 'window.gotoPipelineStageViewPage')}
            </div>
        </div>
    `;
}

function focusPipelineBuild(jobId) {
    currentPipelineJobId = jobId;
    loadPipelineStageView(jobId, pipelineStageViewPage);
}
window.focusPipelineBuild = focusPipelineBuild;

function changePipelineStageViewPageSize(size) {
    setPipelinePageSize(size);
    pipelineStageViewPage = 1;
    if (currentPipelineJobId) {
        loadPipelineStageView(currentPipelineJobId, 1);
    }
}
window.changePipelineStageViewPageSize = changePipelineStageViewPageSize;

function gotoPipelineStageViewPage(page) {
    pipelineStageViewPage = page;
    if (currentPipelineJobId) {
        loadPipelineStageView(currentPipelineJobId, page);
    }
}
window.gotoPipelineStageViewPage = gotoPipelineStageViewPage;

/** 阶段状态归类：success / failed / running / skipped（如回滚时跳过的测试、代码扫描）/ pending（未执行、未知都算 pending） */
function pipelineStageTone(status) {
    switch ((status || '').toUpperCase()) {
        case 'SUCCESS':
        case 'SUCCESSFUL': return 'success';
        case 'FAILURE':
        case 'FAILED': return 'failed';
        case 'IN_PROGRESS':
        case 'RUNNING': return 'running';
        case 'SKIPPED':
        case 'SKIP': return 'skipped';
        default: return 'pending';
    }
}

/** 毫秒 → 耗时文字，格式与后端 formatDuration 一致（Xms / Xs / Xm Ys） */
function formatStageDuration(ms) {
    const n = Math.round(Number(ms) || 0);
    if (n <= 0) return '-';
    if (n < 1000) return n + 'ms';
    const sec = Math.floor(n / 1000);
    return sec < 60 ? (sec + 's') : (Math.floor(sec / 60) + 'm ' + (sec % 60) + 's');
}

/** 阶段耗时（毫秒），用于段内耗时文字和摘要行（阶段合计、最慢阶段）：运行中的按 now - startTimeMillis，其余取 durationMillis；未执行为 0。
 *  段宽不再用它，各段等宽 */
function pipelineStageElapsedMillis(stage, now) {
    const tone = pipelineStageTone(stage.status);
    if (tone === 'pending' || tone === 'skipped') return 0;
    if (tone === 'running' && stage.startTimeMillis) {
        return Math.max(0, (now || Date.now()) - Number(stage.startTimeMillis));
    }
    return Math.max(0, Number(stage.durationMillis) || 0);
}

// ---------- 质量步骤（测试、代码扫描）的阶段结果：stage.report / 日志接口的 report（接口约定 quality-steps-api.md §2） ----------

const PIPELINE_REPORT_GATES = ['OK', 'ERROR', 'NONE', 'UNKNOWN'];

function pipelineReportCountsKnown(report) {
    return ['passed', 'failed', 'skipped'].every(k => report[k] != null && Number.isFinite(Number(report[k])));
}

function pipelineReportGateKey(report) {
    const gate = String(report.gate || '').toUpperCase();
    return PIPELINE_REPORT_GATES.includes(gate) ? gate : 'UNKNOWN';
}

/** 代码扫描没拿到门禁结果时后端给出的失败原因（report.reason），各有一句文案 pipeline.report.scanReason.* */
const PIPELINE_SCAN_REASONS = ['unreachable', 'unauthorized', 'scanner_missing', 'plugin_prefix', 'jdk'];

/** 门禁一项的文字：没拿到结果且有认识的失败原因时显示原因，否则显示门禁结果 */
function pipelineScanGateText(report) {
    const gate = pipelineReportGateKey(report);
    if (gate === 'UNKNOWN' && PIPELINE_SCAN_REASONS.includes(report.reason)) {
        return t('pipeline.report.scanReason.' + report.reason);
    }
    return t('pipeline.report.gate.' + gate);
}

/** 未通过的门禁条件（report.gateConditions），只取对象项 */
function pipelineGateConditions(report) {
    return Array.isArray(report && report.gateConditions)
        ? report.gateConditions.filter(c => c && typeof c === 'object')
        : [];
}

/** 一条未通过条件的纯文本：code_smells：517（要求 ≤ 0）。GT 表示大于阈值不通过，要求写成 ≤；LT 写成 ≥ */
function pipelineGateConditionText(c) {
    const op = c.comparator === 'GT' ? '≤' : (c.comparator === 'LT' ? '≥' : String(c.comparator || ''));
    // t() 用 String.replace 插值，参数里的 $ 要写成 $$
    const arg = v => String(v == null ? '' : v).replace(/\$/g, '$$$$');
    return t('pipeline.report.gateCondition', { metric: arg(c.metric), actual: arg(c.actual), op: arg(op), threshold: arg(c.threshold) });
}

/** 结果的一句话文字（用于 title，纯文本）；没有可显示的结果返回空串 */
function pipelineStageReportText(report) {
    if (!report || typeof report !== 'object') return '';
    if (report.kind === 'test') {
        if (pipelineReportCountsKnown(report)) {
            return t('pipeline.report.testSummary', {
                passed: Number(report.passed), failed: Number(report.failed), skipped: Number(report.skipped)
            });
        }
        return t(report.reportsMissing ? 'pipeline.report.reportsMissing' : 'pipeline.report.noReport');
    }
    if (report.kind === 'code_scan') {
        const text = pipelineScanGateText(report);
        const conditions = pipelineReportGateKey(report) === 'ERROR' ? pipelineGateConditions(report).slice(0, 2) : [];
        return conditions.length ? text + t('pipeline.report.gateConditionsSep') + conditions.map(pipelineGateConditionText).join('；') : text;
    }
    return '';
}

/** 阶段段、列表小阶段格的 title 后缀：「 · 通过 125 · 失败 2 · 跳过 3」 */
function pipelineStageReportTitleSuffix(stage) {
    const text = pipelineStageReportText(stage && stage.report);
    return text ? ' · ' + text : '';
}

/**
 * 通过 / 失败 / 跳过三个数字。compact：阶段卡片里用符号（✓ ✗ ⊘，完整说明在 title）；否则用文字（日志弹窗）。
 * 「只提示不中断」且有失败时失败数加 is-warn（黄色），阶段本身仍是成功。
 */
function renderPipelineReportCounts(report, compact) {
    const warn = report.mode === 'warn' && Number(report.failed) > 0;
    const item = (key, symbol, extra) => {
        const n = Number(report[key]);
        const label = t('pipeline.report.' + key);
        const cls = `stage-report-num is-${key}${n > 0 ? ' has-value' : ''}${extra || ''}`;
        return compact
            ? `<span class="${cls}" title="${escapeHtml(label)} ${n}"><span aria-hidden="true">${/* html-safe: 固定符号 */ symbol}</span>${n}</span>`
            : `<span class="${cls}">${escapeHtml(label)} <strong>${n}</strong></span>`;
    };
    return item('passed', '✓') + item('failed', '✗', warn ? ' is-warn' : '') + item('skipped', '⊘');
}

function renderPipelineReportGate(report) {
    const gate = pipelineReportGateKey(report);
    return `<span class="stage-report-gate is-${/* html-safe: 固定取值 */ gate.toLowerCase()}">${escapeHtml(pipelineScanGateText(report))}</span>`;
}

/** 阶段卡片：阶段条下一行，列出有结果的质量步骤（点击打开该阶段日志）；没有就不输出 */
function renderPipelineStageReportsRow(jobId, stages) {
    const items = (stages || []).filter(stage => pipelineStageReportText(stage.report)).map(stage => {
        const report = stage.report;
        const name = stage.name || t('pipeline.stage.fallback');
        const body = report.kind === 'test'
            ? (pipelineReportCountsKnown(report)
                ? renderPipelineReportCounts(report, true)
                : `<span class="stage-report-muted">${escapeHtml(pipelineStageReportText(report))}</span>`)
            : renderPipelineReportGate(report);
        return `<button type="button" class="pipeline-stage-report"
             data-pipeline-action="stage-log"
             data-job-id="${escapeHtml(jobId)}"
             data-stage-id="${escapeHtml(stage.id)}"
             data-stage-name="${escapeHtml(name)}"
             title="${escapeHtml(name)} · ${escapeHtml(pipelineStageReportText(report))}"><span class="pipeline-stage-report-name">${escapeHtml(name)}</span>${/* html-safe: 已转义 */ body}</button>`;
    });
    return items.length ? `<div class="pipeline-stage-reports">${/* html-safe: 已转义 */ items.join('')}</div>` : '';
}

/** 日志弹窗里未通过的门禁条件列表；没有条件（或门禁不是未通过）返回空串 */
function renderPipelineGateConditions(report) {
    const conditions = pipelineReportGateKey(report) === 'ERROR' ? pipelineGateConditions(report) : [];
    if (!conditions.length) return '';
    const items = conditions.map(c => `<li class="stage-report-condition">${escapeHtml(pipelineGateConditionText(c))}</li>`).join('');
    return `<div class="stage-report-conditions"><span class="stage-report-conditions-title">${t('pipeline.report.gateConditions')}</span><ul>${/* html-safe: 已转义 */ items}</ul></div>`;
}

/** 日志弹窗顶部的结果条（stepType 暂不参与判断，以 report.kind 为准）；没有结果返回空串 */
function renderPipelineStageLogReport(report) {
    if (!pipelineStageReportText(report)) return '';
    if (report.kind === 'code_scan') {
        const url = typeof report.dashboardUrl === 'string' && /^https?:\/\//i.test(report.dashboardUrl) ? report.dashboardUrl : '';
        return `<div class="stage-report stage-report--scan">
            <span class="stage-report-title">${t('pipeline.report.scanTitle')}</span>
            ${renderPipelineReportGate(report)}
            ${report.projectKey ? `<span class="stage-report-muted">${t('pipeline.report.projectKey')} <code>${escapeHtml(report.projectKey)}</code></span>` : ''}
            ${url ? `<a class="stage-report-link" href="${escapeHtml(url)}" target="_blank" rel="noopener noreferrer">${t('pipeline.report.openSonar')}</a>` : ''}
            ${/* html-safe: 已转义 */ renderPipelineGateConditions(report)}
        </div>`;
    }
    const known = pipelineReportCountsKnown(report);
    const failed = Number(report.failed) || 0;
    const tone = !known ? 'unknown' : (failed > 0 ? (report.mode === 'warn' ? 'warn' : 'fail') : 'ok');
    const cases = Array.isArray(report.failedCases) ? report.failedCases : [];
    let casesHtml = '';
    if (cases.length) {
        const list = cases.map(c => {
            const suite = c && c.suite ? `<span class="stage-report-case-suite">${escapeHtml(c.suite)}</span>` : '';
            const name = c && c.name ? `<span class="stage-report-case-test">${escapeHtml(c.name)}</span>` : '';
            const msg = c && c.message ? `<pre class="stage-report-case-msg">${escapeHtml(c.message)}</pre>` : '';
            return `<li class="stage-report-case"><div class="stage-report-case-name">${suite}${suite && name ? '<span class="stage-report-case-dot">.</span>' : ''}${name}</div>${msg}</li>`;
        }).join('');
        casesHtml = `<details class="stage-report-cases" open>
            <summary>${t('pipeline.report.failedCases', { n: cases.length })}</summary>
            <ol>${/* html-safe: 已转义 */ list}</ol>
            ${report.truncated ? `<div class="stage-report-more">${t('pipeline.report.truncated')}</div>` : ''}
        </details>`;
    } else if (report.truncated) {
        casesHtml = `<div class="stage-report-more">${t('pipeline.report.truncated')}</div>`;
    }
    const head = known
        ? renderPipelineReportCounts(report, false)
            + (Number(report.files) > 0 ? `<span class="stage-report-muted">${t('pipeline.report.files', { n: Number(report.files) })}</span>` : '')
        : `<span class="stage-report-muted">${escapeHtml(pipelineStageReportText(report))}</span>`;
    return `<div class="stage-report stage-report--test is-${tone}">
        <div class="stage-report-head"><span class="stage-report-title">${t('pipeline.report.testTitle')}</span>${/* html-safe: 已转义 */ head}</div>
        ${/* html-safe: 已转义 */ casesHtml}
    </div>`;
}

/** 日志轮询时调用：结果没变不重画（保留用户展开 / 收起失败用例的状态） */
function updatePipelineStageLogReport(ctx, report) {
    const holder = document.getElementById('pipelineStageLogReport');
    if (!holder) return;
    const key = JSON.stringify(report || null);
    if (ctx.reportKey === key) return;
    ctx.reportKey = key;
    holder.innerHTML = renderPipelineStageLogReport(report);
}

/**
 * 构建历史里一次构建的阶段条：每段等宽、平分一行（含未执行 / 跳过的虚线段），阶段数相同的构建第 N 段上下对齐；
 * 宽度全由样式决定，脚本不写 flex-grow；颜色只表达状态；下面一行摘要（总耗时、最慢阶段），失败的构建再加一行失败原因（点击打开该阶段日志）。
 */
function renderPipelineStageBar(build) {
    const jobId = build.jobId;
    const stages = build.stages || [];
    const now = Date.now();
    const items = stages.map(stage => ({ stage, tone: pipelineStageTone(stage.status), ms: pipelineStageElapsedMillis(stage, now) }));

    const segsHtml = items.map(({ stage, tone, ms }) => {
        const name = stage.name || t('pipeline.stage.fallback');
        const duration = tone === 'running' ? formatStageDuration(ms) : (stage.durationText || formatStageDuration(ms));
        const statusText = t('pipeline.stage.tone.' + tone);
        // 已跳过的段：段内第二项写「已跳过」而不是耗时（耗时恒为 0），悬停也不带耗时
        const detail = tone === 'skipped' ? statusText : duration;
        const label = tone === 'pending'
            ? ''
            : `<span class="pipeline-stage-seg-label"><span class="pipeline-stage-seg-name">${escapeHtml(name)}</span><span class="pipeline-stage-seg-sep"> · </span><span class="pipeline-stage-seg-duration">${escapeHtml(detail)}</span></span>`;
        const titleText = tone === 'skipped' ? `${name} · ${statusText}` : `${name} · ${duration} · ${statusText}`;
        return `<div class="pipeline-stage-seg is-${/* html-safe: 固定值 */ tone}"
             title="${escapeHtml(titleText)}${escapeHtml(pipelineStageReportTitleSuffix(stage))}"
             data-pipeline-action="stage-log"
             data-job-id="${escapeHtml(jobId)}"
             data-stage-id="${escapeHtml(stage.id)}"
             data-stage-name="${escapeHtml(name)}">${/* html-safe: 上面已转义 */ label}</div>`;
    }).join('');

    const totalMs = items.reduce((sum, it) => sum + it.ms, 0);
    let summaryHtml = '';
    // 阶段合计与最慢阶段占比用同一基准（各阶段毫秒数之和，运行中按 now - startTimeMillis）；卡片头部的构建总耗时不变
    const totalText = formatStageDuration(totalMs);
    const slowest = items.reduce((best, it) => (it.ms > 0 && (!best || it.ms > best.ms)) ? it : best, null);
    if (slowest && totalMs > 0) {
        const pct = Math.round(slowest.ms * 100 / totalMs);
        const slowName = slowest.stage.name || t('pipeline.stage.fallback');
        const slowDuration = slowest.tone === 'running' ? formatStageDuration(slowest.ms) : (slowest.stage.durationText || formatStageDuration(slowest.ms));
        summaryHtml = `<div class="pipeline-stage-summary">
            <span>${t('pipeline.stage.stageTotal')}<span class="pipeline-stage-summary-num">${escapeHtml(totalText)}</span></span>
            <span class="pipeline-stage-summary-sep"> · </span>
            <span>${t('pipeline.stage.slowest')}${escapeHtml(slowName)} <span class="pipeline-stage-summary-num">${escapeHtml(slowDuration)}</span>（${/* html-safe: 数字 */ pct}%）</span>
        </div>`;
    }

    let failureHtml = '';
    const failed = items.find(it => it.tone === 'failed');
    if (failed) {
        const name = failed.stage.name || t('pipeline.stage.fallback');
        // t() 用 String.replace 插值，参数里的 $ 要写成 $$；错误信息单独放一个 span，不经过插值
        const safeName = escapeHtml(name).replace(/\$/g, '$$$$');
        const reason = failed.stage.errorMessage
            ? t('pipeline.stage.failureAt', { name: safeName }) + `<span class="pipeline-stage-failure-msg">${escapeHtml(failed.stage.errorMessage)}</span>`
            : t('pipeline.stage.failureAtFallback', { name: safeName }) + `<span class="pipeline-stage-failure-msg">${t('pipeline.stage.failureFallback')}</span>`;
        failureHtml = `<button type="button" class="pipeline-stage-failure"
             data-pipeline-action="stage-log"
             data-job-id="${escapeHtml(jobId)}"
             data-stage-id="${escapeHtml(failed.stage.id)}"
             data-stage-name="${escapeHtml(name)}"
             title="${escapeHtml(failed.stage.errorMessage || t('pipeline.stage.failureFallback'))}">${/* html-safe: 参数已转义 */ reason}</button>`;
    }

    return `<div class="pipeline-build-stages pipeline-stage-bar">${/* html-safe: 段内已转义 */ segsHtml}</div>${/* html-safe: 已转义 */ summaryHtml}${/* html-safe: 已转义 */ renderPipelineStageReportsRow(jobId, stages)}${/* html-safe: 已转义 */ failureHtml}`;
}

/**
 * 段内文字分三档；渲染后和窗口尺寸变化时调用：
 * 1. 放得下「阶段名 · 耗时」→ 原样显示；
 * 2. 放不下 → 只显示阶段名（加 is-name-only，去掉「· 耗时」），阶段名仍放不下时末尾省略号；
 * 3. 连约两个汉字（2 × 段内字号，阶段名更短时按阶段名宽度）都放不下 → 只留颜色（加 is-compact）。
 * 悬停 title 始终是完整的「阶段名 · 耗时 · 状态」。
 */
function fitPipelineStageLabels(root) {
    const scope = root || document;
    scope.querySelectorAll('.pipeline-stage-seg').forEach(seg => {
        const label = seg.querySelector('.pipeline-stage-seg-label');
        seg.classList.remove('is-compact', 'is-name-only');
        if (!label) return;
        const room = seg.clientWidth - 12;
        if (label.scrollWidth <= room) return;
        const name = label.querySelector('.pipeline-stage-seg-name');
        const nameWidth = name ? name.getBoundingClientRect().width : label.scrollWidth;
        const twoChars = 2 * (parseFloat(getComputedStyle(seg).fontSize) || 12);
        if (room < Math.min(nameWidth, twoChars)) {
            seg.classList.add('is-compact');
        } else {
            seg.classList.add('is-name-only');
        }
    });
}

let pipelineStageLabelResizeBound = false;
function bindPipelineStageLabelResize() {
    if (pipelineStageLabelResizeBound) return;
    pipelineStageLabelResizeBound = true;
    let timer = null;
    window.addEventListener('resize', () => {
        clearTimeout(timer);
        timer = setTimeout(() => fitPipelineStageLabels(document.getElementById('pipelineJobsView')), 100);
    });
}

async function showPipelineStageLog(jobId, stageId, stageName, rowJobId) {
    if (typeof window.showModal !== 'function') {
        notify(t('pipeline.msg.modalNotLoaded'));
        return;
    }

    stopPipelineStageLogPolling();
    const ctx = {
        jobId,
        stageId,
        stageName,
        rowId: rowJobId != null ? rowJobId : null,
        offset: 0,
        buffer: '',
        finalReloadDone: false
    };
    window.__pipelineStageLogContext = ctx;
    window.showModal(
        `${t('pipeline.stage.logTitle')} - ${escapeHtml(stageName || t('pipeline.stage.fallback'))}`,
        `<div class="pipeline-stage-log-head">
             <div id="pipelineStageLogMeta" style="font-size:12px;color:#6b7280;">${t('common.loading')}</div>
             <div id="pipelineStageLogRetry" class="pipeline-stage-retry-bar"></div>
         </div>
         <div id="pipelineStageLogReport" class="pipeline-stage-log-report"></div>
         <div id="pipelineStageLogBox" style="padding:12px 16px 20px;color:var(--text-4);">${t('common.loading')}</div>`,
        null
    );

    await Promise.all([refreshPipelineStageLog(true), loadPipelineStageRetryBar(ctx)]);
    startPipelineStageLogPolling();
}

async function refreshPipelineStageLog(forceScroll) {
    const ctx = window.__pipelineStageLogContext;
    if (!ctx || !ctx.jobId || !ctx.stageId) {
        return;
    }
    const box = document.getElementById('pipelineStageLogBox');
    const meta = document.getElementById('pipelineStageLogMeta');
    if (!box) {
        stopPipelineStageLogPolling();
        return;
    }

    try {
        let guard = 0;
        let running = false;
        let status = '-';
        while (guard < 32) {
            guard += 1;
            const response = await fetch(
                `/api/pipeline-run/${ctx.jobId}/stage/${encodeURIComponent(ctx.stageId)}/log?offset=${ctx.offset || 0}`
            );
            if (!response.ok) {
                throw new Error(await handleApiError(response));
            }
            const data = await response.json();
            running = !!data.running;
            status = data.status || '-';
            updatePipelineStageLogReport(ctx, data.report);

            // 步骤刚结束时文件可能被终态完整日志覆盖，强制从头读一次
            if (ctx.wasRunning && !running) {
                ctx.wasRunning = false;
                ctx.offset = 0;
                ctx.buffer = '';
                continue;
            }
            ctx.wasRunning = running;

            // 文件被重写变短：从头再读
            if (data.reset || (typeof data.size === 'number' && data.size < (ctx.offset || 0))) {
                ctx.offset = 0;
                ctx.buffer = '';
                continue;
            }

            const chunk = data.log || '';
            if (chunk) {
                ctx.buffer = (ctx.buffer || '') + chunk;
            }
            ctx.offset = typeof data.nextOffset === 'number' ? data.nextOffset : (ctx.offset || 0);

            if (meta) {
                const sizeText = typeof data.size === 'number' ? ` · ${data.size} bytes` : '';
                meta.innerHTML = running
                    ? `<span style="color:#2563eb;">● ${t('pipeline.stage.running')}</span> · ${t('common.status')} ${escapeHtml(formatBuildStatus(status))}${sizeText} · ${t('pipeline.stage.incremental')}`
                    : `<span>${t('common.status')} ${escapeHtml(formatBuildStatus(status))}</span>${sizeText}`;
            }

            // 执行中：本轮先展示，等下次轮询再拉新增量
            if (running) {
                break;
            }
            // 已结束：把剩余 chunk 拉完
            if (data.eof) {
                break;
            }
        }

        const pre = box.querySelector('pre');
        const logText = ctx.buffer || t('pipeline.stage.noLog');
        const nearBottom = pre
            ? (pre.scrollTop + pre.clientHeight >= pre.scrollHeight - 40)
            : true;

        box.innerHTML = `<pre style="margin:0; white-space:pre-wrap; background:#1e1e1e; color:#d4d4d4; padding:16px; border-radius:4px; max-height:60vh; overflow:auto;">${escapeHtml(logText)}</pre>`;
        const newPre = box.querySelector('pre');
        if (newPre && (forceScroll || running || nearBottom)) {
            newPre.scrollTop = newPre.scrollHeight;
        }

        if (!running) {
            stopPipelineStageLogPolling();
        }
    } catch (error) {
        box.innerHTML = `<div style="color:#dc2626;">${t('common.loadFailed')}: ${escapeHtml(error.message)}</div>`;
    }
}

function startPipelineStageLogPolling() {
    stopPipelineStageLogPolling();
    window.__pipelineStageLogTimer = setInterval(() => {
        if (document.hidden) return;
        refreshPipelineStageLog(false);
    }, 1000);
}

function stopPipelineStageLogPolling() {
    if (window.__pipelineStageLogTimer) {
        clearInterval(window.__pipelineStageLogTimer);
        window.__pipelineStageLogTimer = null;
    }
}

// 切回页面时，正在进行的轮询立刻补刷一次
if (typeof window.onPageVisible === 'function') {
    window.onPageVisible(() => {
        if (pipelineListPollTimer && pipelineListPollTick) pipelineListPollTick();
        if (pipelinePollTimer && pipelinePollTick) pipelinePollTick();
        if (window.__pipelineStageLogTimer) refreshPipelineStageLog(false);
    });
}

window.showPipelineStageLog = showPipelineStageLog;
window.stopPipelineStageLogPolling = stopPipelineStageLogPolling;

function startPipelinePolling() {
    stopPipelinePolling();
    // 先立即刷一次，再按 1s 轮询，保证步骤状态接近实时
    const tick = async () => {
        if (document.hidden) return;
        if (!currentPipelineJobId) return;
        try {
            const view = await loadPipelineStageView(currentPipelineJobId, pipelineStageViewPage, { fromPoll: true });
            if (!view) return;
            const hasBuilding = (view.buildHistory || []).some(b => b.building)
                || ['BUILDING', 'DEPLOYING', 'PENDING'].includes(String(view.currentStatus || '').toUpperCase());
            if (!hasBuilding) {
                stopPipelinePolling();
            }
        } catch (e) {
            console.warn('Pipeline polling failed', e);
        }
    };
    tick();
    pipelinePollTick = tick;
    pipelinePollTimer = setInterval(tick, 1000);
}

function stopPipelinePolling() {
    if (pipelinePollTimer) {
        clearInterval(pipelinePollTimer);
        pipelinePollTimer = null;
    }
}

function getStatusIcon(status, building) {
    if (building) return ('<span title="' + t('pipeline.status.running') + '">🔄</span>');
    switch ((status || '').toUpperCase()) {
        case 'SUCCESS': return ('<span title="' + t('pipeline.status.success') + '">✓</span>');
        case 'FAILED': return ('<span title="' + t('pipeline.status.failed') + '">✗</span>');
        case 'BUILDING':
        case 'DEPLOYING': return ('<span title="' + t('pipeline.status.running') + '">🔄</span>');
        case 'CREATED': return ('<span title="' + t('common.buildStatus.created') + '">○</span>');
        default: return ('<span title="' + t('pipeline.run.waiting') + '">○</span>');
    }
}

function getStageStatusIcon(status) {
    switch ((status || '').toUpperCase()) {
        case 'SUCCESS':
        case 'SUCCESSFUL': return '✓';
        case 'FAILURE':
        case 'FAILED': return '✗';
        case 'IN_PROGRESS':
        case 'RUNNING': return '🔄';
        default: return '○';
    }
}

function getStageBg(status) {
    switch (pipelineStageTone(status)) {
        case 'success': return 'var(--success-soft)';
        case 'failed': return 'var(--danger-soft)';
        case 'running': return 'var(--info-soft)';
        default: return 'var(--bg-subtle)';
    }
}

async function showCreatePipelineTaskModal() {
    await openPipelineTaskModal(null);
}
window.showCreatePipelineTaskModal = showCreatePipelineTaskModal;

async function showEditPipelineTaskModal(jobId) {
    await openPipelineTaskModal(jobId);
}
window.showEditPipelineTaskModal = showEditPipelineTaskModal;

// 编辑任务时原模版不在可选列表里（已停用、是 cd 类型或已不存在）：保留原值并标注，照原值提交，由后端决定能不能保存
function keptPipelineTemplateOptionHtml(templateId, allPipelines, enabledPipelines) {
    if (templateId == null || templateId === '' || enabledPipelines.some(p => String(p.id) === String(templateId))) {
        return '';
    }
    const pipeline = (allPipelines || []).find(p => String(p.id) === String(templateId));
    if (!pipeline) {
        return keptOptionHtml(templateId, t('common.optionMissing', { name: '#' + templateId }), 'missing');
    }
    if (pipeline.status === 1 || pipeline.status == null) {
        return keptOptionHtml(templateId, pipeline.name, 'kept');
    }
    return keptOptionHtml(templateId, t('common.optionDisabled', { name: pipeline.name }), 'disabled');
}

async function openPipelineTaskModal(jobId) {
    if (typeof window.showModal !== 'function') {
        notify(t('pipeline.msg.modalNotLoadedRefresh'));
        return;
    }

    let editingJob = null;
    if (jobId) {
        try {
            const jobResp = await fetch(`/api/pipeline-run/${jobId}`);
            if (!jobResp.ok) {
                throw new Error(await handleApiError(jobResp));
            }
            editingJob = await jobResp.json();
            if (editingJob.editable === false || editingJob.building) {
                notify(t('pipeline.msg.runningNoEdit'));
                return;
            }
        } catch (error) {
            notify((t('pipeline.msg.jobLoadFailed') + ': ') + error.message);
            return;
        }
    }

    const services = typeof window.getServicesList === 'function'
        ? await window.getServicesList()
        : [];

    if (!services.length) {
        notify(t('pipeline.form.noServices'));
        return;
    }

    let pipelines = [];
    try {
        const pipelineResp = await fetch('/api/pipeline/list');
        if (pipelineResp.ok) {
            pipelines = await pipelineResp.json();
        }
    } catch (error) {
        console.error('Load pipelines error:', error);
    }

    const enabledPipelines = (pipelines || []).filter(p =>
        (p.status === 1 || p.status == null) && p.pipelineType !== 'cd');
    if (!enabledPipelines.length) {
        notify(t('pipeline.form.noTemplates'));
        return;
    }

    let envs = [];
    try {
        const envResp = await fetch('/api/build/envs');
        if (envResp.ok) {
            envs = await envResp.json();
        }
    } catch (error) {
        console.error('Load envs error:', error);
    }

    if (!envs.length) {
        notify(t('pipeline.form.noEnvs'));
        return;
    }

    const isEdit = !!editingJob;
    const defaultPipelineId = editingJob?.pipelineTemplateId || enabledPipelines[0].id;
    const defaultGitType = editingJob?.gitType || 'branch';
    const formId = isEdit ? 'editPipelineTaskForm' : 'createPipelineTaskForm';
    const content = `
        <form id="${formId}" class="modal-form-scroll">
            ${isEdit ? `<input type="hidden" name="jobId" value="${editingJob.id}">` : ''}
            <div class="form-item">
                <label>${t('pipeline.form.env')}${REQUIRED_MARK}</label>
                <select name="envId" required>
                    <option value="">${t('common.selectEnv')}</option>
                    ${envs.map(e => `
                        <option value="${e.id}" ${editingJob && String(e.id) === String(editingJob.envId) ? 'selected' : ''}>
                            ${escapeHtml(e.name)}
                        </option>
                    `).join('')}
                </select>
            </div>
            <div class="form-item">
                <label>${t('pipeline.form.service')}${REQUIRED_MARK}</label>
                <div class="searchable-select" id="pipelineTaskServicePicker">
                    <input type="text" class="searchable-select-input" id="pipelineTaskServiceSearch" aria-required="true"
                           placeholder="${t('pipeline.form.serviceSearch')}" autocomplete="off" spellcheck="false">
                    <div class="searchable-select-dropdown" id="pipelineTaskServiceDropdown" hidden></div>
                    <select name="serviceId" id="pipelineTaskServiceSelect" required class="searchable-select-native">
                        <option value="">${t('common.selectService')}</option>
                        ${services.map(s => `
                            <option value="${s.id}"
                                    ${editingJob && String(s.id) === String(editingJob.serviceId) ? 'selected' : ''}
                                    data-service-name="${escapeHtml(s.name)}"
                                    data-git-repo="${escapeHtml(s.gitRepo || '')}">
                                ${escapeHtml(s.name)} (${escapeHtml(s.code || s.name)})
                            </option>
                        `).join('')}
                    </select>
                </div>
            </div>
            <div class="form-item">
                <label>${t('pipeline.form.template')}${REQUIRED_MARK}</label>
                <select name="pipelineTemplateId" required>
                    ${enabledPipelines.map(p => `
                        <option value="${p.id}" ${String(p.id) === String(defaultPipelineId) ? 'selected' : ''}>
                            ${escapeHtml(p.name)}${p.description ? ' - ' + escapeHtml(p.description) : ''}
                        </option>
                    `).join('')}
                    ${/* html-safe: keptOptionHtml 内部已转义 */ isEdit ? keptPipelineTemplateOptionHtml(editingJob.pipelineTemplateId, pipelines, enabledPipelines) : ''}
                </select>
            </div>
            <div class="form-item">
                <label>${t('pipeline.col.ref')}${REQUIRED_MARK}</label>
                <select name="gitType" id="pipelineTaskGitTypeSelect" required onchange="onPipelineGitTypeChange()">
                    ${renderPipelineGitTypeOptions(defaultGitType)}
                </select>
            </div>
            <div class="form-item" id="pipelineTaskRefField">
                <label id="pipelineTaskRefLabel">Git ${escapeHtml(getPipelineGitTypeLabel(defaultGitType))}${REQUIRED_MARK}</label>
                <div style="display:flex;gap:8px;align-items:center;">
                    <select name="branch" id="pipelineTaskBranchSelect" required style="flex:1;">
                        <option value="${isEdit && editingJob?.branch ? escapeHtml(editingJob.branch) : ''}" ${isEdit && editingJob?.branch ? 'selected' : ''}>
                            ${isEdit && editingJob?.branch ? escapeHtml(editingJob.branch) : t('pipeline.ref.selectServiceThenLoad')}
                        </option>
                    </select>
                    <button type="button" class="btn-secondary" onclick="loadPipelineGitRefs()">${t('pipeline.ref.load')}</button>
                </div>
                <small id="pipelineTaskRefHint" style="color:var(--text-3);display:block;margin-top:4px;">${t('pipeline.ref.hint', { type: escapeHtml(getPipelineGitTypeLabel(defaultGitType)) })}</small>
            </div>
            <div class="form-item">
                <label>${t('pipeline.form.replicas')}</label>
                <input type="number" name="replicas" id="pipelineTaskReplicas" min="0" max="${/* html-safe: 数字常量 */ REPLICAS_MAX}" step="1" inputmode="numeric"
                       value="${editingJob && editingJob.replicas != null ? escapeHtml(String(editingJob.replicas)) : ''}">
                <small style="color:var(--text-3);display:block;margin-top:4px;">${t('pipeline.form.replicasHint')}</small>
            </div>
            <div class="form-item">
                <label style="display: flex; align-items: center; gap: 8px;">
                    <input type="checkbox" name="webhookEnabled" data-original="${isEdit && editingJob?.webhookEnabled ? "1" : "0"}" ${isEdit && editingJob?.webhookEnabled ? "checked" : ""}> ${t('pipeline.webhook.label')}
                </label>
                <small id="pipelineWebhookHint" style="color:var(--text-3);display:block;margin-top:4px;">${t('pipeline.webhook.scope')}</small>
            </div>
            ${isEdit ? '' : `<div class="form-item">
                <label style="display: flex; align-items: center; gap: 8px;">
                    <input type="checkbox" name="runNow"> ${t('pipeline.form.runNow')}
                </label>
                <small style="color:var(--text-3);display:block;margin-top:4px;">${t('pipeline.form.runNowHint')}</small>
            </div>`}
        </form>
    `;

    window.showModal(isEdit ? t('pipeline.form.editTitle') : t('pipeline.form.createTitle'), content,
        isEdit ? submitEditPipelineTask : submitCreatePipelineTask);
    bindPipelineReplicasPlaceholder(formId, envs, editingJob);

    setTimeout(() => {
        bindPipelineTaskFormSuggest(formId);
        initPipelineServiceSearchableSelect();
        const serviceSelect = document.getElementById('pipelineTaskServiceSelect');
        const initialServiceId = serviceSelect?.value;
        const initialBranch = editingJob?.branch || '';
        if (initialServiceId) {
            loadServiceBranches(initialServiceId, initialBranch);
        }
        renderPipelineWebhookHint();
    }, 100);
}

// 服务下拉挂在 document 上的点击监听：再次初始化（下一次打开弹窗）时撤掉上一次的，不累积
let pipelineServicePickerAbort = null;

function initPipelineServiceSearchableSelect() {
    const picker = document.getElementById('pipelineTaskServicePicker');
    const select = document.getElementById('pipelineTaskServiceSelect');
    const search = document.getElementById('pipelineTaskServiceSearch');
    const dropdown = document.getElementById('pipelineTaskServiceDropdown');
    if (!picker || !select || !search || !dropdown || picker.dataset.ready === '1') return;
    picker.dataset.ready = '1';

    const items = Array.from(select.options).slice(1).map(opt => ({
        value: opt.value,
        label: (opt.textContent || '').trim(),
        name: (opt.getAttribute('data-service-name') || '').trim(),
        code: (() => {
            const text = (opt.textContent || '').trim();
            const m = text.match(/\(([^)]+)\)\s*$/);
            return m ? m[1].trim() : '';
        })()
    }));

    function selectedLabel() {
        if (!select.value || select.selectedIndex <= 0) return '';
        return (select.options[select.selectedIndex].textContent || '').trim();
    }

    function syncDisplay() {
        search.value = selectedLabel();
        if (!search.value) {
            search.placeholder = t('pipeline.form.serviceSearch');
        }
    }

    function render(filterText) {
        const q = (filterText || '').trim().toLowerCase();
        const matched = items.filter(it => {
            if (!q) return true;
            return it.label.toLowerCase().includes(q)
                || it.name.toLowerCase().includes(q)
                || it.code.toLowerCase().includes(q);
        });
        if (!matched.length) {
            dropdown.innerHTML = ('<div class="searchable-select-empty">' + t('pipeline.form.noMatch') + '</div>');
            return;
        }
        dropdown.innerHTML = matched.map(it => `
            <button type="button" class="searchable-select-option${it.value === select.value ? ' is-active' : ''}"
                    data-value="${escapeHtml(it.value)}">${escapeHtml(it.label)}</button>
        `).join('');
    }

    function openDropdown(clearForSearch) {
        picker.classList.add('is-open');
        dropdown.hidden = false;
        if (clearForSearch) {
            search.value = '';
        }
        render(search.value);
    }

    function closeDropdown() {
        picker.classList.remove('is-open');
        dropdown.hidden = true;
        syncDisplay();
    }

    search.addEventListener('focus', () => openDropdown(true));
    search.addEventListener('click', () => openDropdown(true));
    search.addEventListener('input', () => {
        openDropdown(false);
        render(search.value);
    });
    search.addEventListener('keydown', (e) => {
        if (e.key === 'Escape') {
            e.preventDefault();
            closeDropdown();
            search.blur();
        } else if (e.key === 'Enter' && !e.isComposing && picker.classList.contains('is-open')) {
            // 下拉开着时回车只用来选：只剩一个匹配项就选中它，不提交弹窗
            e.preventDefault();
            const options = dropdown.querySelectorAll('.searchable-select-option');
            if (options.length === 1) {
                options[0].click();
            } else {
                closeDropdown();
            }
        }
    });

    dropdown.addEventListener('mousedown', (e) => {
        // 避免点选项时 input 失焦先关闭
        e.preventDefault();
    });
    dropdown.addEventListener('click', (e) => {
        const btn = e.target.closest('.searchable-select-option');
        if (!btn) return;
        select.value = btn.getAttribute('data-value') || '';
        select.dispatchEvent(new Event('change', { bubbles: true }));
        closeDropdown();
    });

    if (pipelineServicePickerAbort) pipelineServicePickerAbort.abort();
    const abort = new AbortController();
    pipelineServicePickerAbort = abort;
    document.addEventListener('click', (e) => {
        if (!picker.isConnected) {
            // 弹窗已关闭：撤掉监听
            abort.abort();
            return;
        }
        if (!picker.contains(e.target)) {
            closeDropdown();
        }
    }, { signal: abort.signal });

    syncDisplay();
}

async function renderPipelineWebhookHint() {
    const hint = document.getElementById('pipelineWebhookHint');
    if (!hint) return;
    try {
        const resp = await fetch('/api/webhook/info');
        if (!resp.ok) return;
        const info = await resp.json();
        const url = `${window.location.origin}${info.path || '/api/webhook/git'}`;
        hint.innerHTML = info.enabled
            ? t('pipeline.webhook.enabledHint', { url: '<code>' + escapeHtml(url) + '</code>' })
            : ('<span style="color:#b45309;">' + t('pipeline.webhook.disabledHint') + '</span>');
    } catch (e) {
        // 提示信息加载失败不影响表单
    }
}

async function savePipelineWebhookSetting(jobId, enabled) {
    const resp = await fetch(`/api/pipeline-run/${jobId}/webhook`, {
        method: 'PUT',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({ enabled })
    });
    if (!resp.ok) {
        let message = resp.statusText;
        try {
            const body = await resp.json();
            message = body.message || body.error || message;
        } catch (e) {
            // ignore
        }
        throw new Error(message);
    }
}

async function loadServiceBranches(serviceId, selectedBranch, options = {}) {
    const { showAlertOnError = false, requireService = true } = options;
    const branchSelect = document.getElementById('pipelineTaskBranchSelect');
    if (!branchSelect) return false;

    const gitTypeSelect = document.getElementById('pipelineTaskGitTypeSelect');
    const gitType = gitTypeSelect?.value === 'tag' ? 'tag' : 'branch';
    const refLabel = getPipelineGitTypeLabel(gitType);
    const labelEl = document.getElementById('pipelineTaskRefLabel');
    const hintEl = document.getElementById('pipelineTaskRefHint');
    if (labelEl) labelEl.innerHTML = `Git ${escapeHtml(refLabel)}${/* html-safe: 固定的必填星号 */ REQUIRED_MARK}`;
    // required-mark-dynamic：这里只换标签文字，对应的下拉框 #pipelineTaskBranchSelect 在表单里带 required
    if (hintEl) hintEl.textContent = t('pipeline.ref.hint', { type: refLabel });

    if (!serviceId) {
        if (requireService) {
            resetPipelineBranchSelect(t('pipeline.ref.selectServiceFirst'));
        }
        return false;
    }

    branchSelect.innerHTML = `<option value="">${t('pipeline.ref.loading', { type: escapeHtml(refLabel) })}</option>`;
    branchSelect.disabled = true;

    try {
        const response = await fetch(`/api/build/service/${serviceId}/branches?type=${encodeURIComponent(gitType)}`);
        if (!response.ok) {
            let message = `HTTP ${response.status}`;
            try {
                const body = await response.json();
                message = body.message || body.error || message;
            } catch (e) {
                // 响应体不是 JSON，保留状态码
            }
            throw new Error(message);
        }
        let branches = await response.json();
        if (!Array.isArray(branches)) {
            branches = [];
        }
        const unique = [...new Set(branches.filter(b => b && String(b).trim()))];
        if (!unique.length) {
            branchSelect.innerHTML = `<option value="">${gitType === 'tag' ? t('pipeline.ref.noTags') : t('pipeline.ref.noBranches')}</option>`;
            branchSelect.disabled = false;
            return false;
        }

        const preferred = selectedBranch
            || unique.find(b => ['main', 'master', 'develop'].includes(b))
            || unique[0];
        branchSelect.innerHTML = unique.map(b => `
            <option value="${escapeHtml(b)}" ${b === preferred ? 'selected' : ''}>${escapeHtml(b)}</option>
        `).join('');
        // 原分支 / Tag 已从仓库删除：保留原值并标注，不悄悄换成第一项
        if (selectedBranch && !unique.includes(selectedBranch)) {
            keepSelectValue(branchSelect, selectedBranch, t('common.optionMissing', { name: selectedBranch }), 'missing');
        }
        branchSelect.disabled = false;
        return true;
    } catch (error) {
        console.error('Load git refs error:', error);
        // 编辑已有任务时保留原来的分支/Tag，避免列表拉不到就无法保存其他改动
        branchSelect.innerHTML = selectedBranch
            ? `<option value="${escapeHtml(selectedBranch)}" selected>${escapeHtml(selectedBranch)}${t('pipeline.ref.listFailedSuffix')}</option>`
            : ('<option value="">' + t('common.loadFailed') + '</option>');
        branchSelect.disabled = false;
        if (hintEl) hintEl.textContent = t('pipeline.ref.loadFailedWith', { type: refLabel, reason: error.message });
        if (showAlertOnError) {
            notify(t('pipeline.ref.loadFailedWith', { type: 'Git ' + refLabel, reason: error.message }), 'error');
        }
        return false;
    }
}
window.loadServiceBranches = loadServiceBranches;

function resetPipelineBranchSelect(message) {
    const branchSelect = document.getElementById('pipelineTaskBranchSelect');
    if (!branchSelect) return;
    branchSelect.innerHTML = `<option value="">${message || t('pipeline.ref.selectServiceThenLoad')}</option>`;
    branchSelect.disabled = false;
}

async function loadPipelineGitRefs() {
    const serviceSelect = document.getElementById('pipelineTaskServiceSelect');
    const serviceId = serviceSelect?.value;
    if (!serviceId) {
        notify(t('pipeline.ref.selectServiceFirst'));
        return;
    }
    const branchSelect = document.getElementById('pipelineTaskBranchSelect');
    const current = branchSelect?.value || '';
    await loadServiceBranches(serviceId, current || null, { showAlertOnError: true, requireService: true });
}
window.loadPipelineGitRefs = loadPipelineGitRefs;

function onPipelineGitTypeChange() {
    resetPipelineBranchSelect();
}
window.onPipelineGitTypeChange = onPipelineGitTypeChange;

/**
 * 副本数留空时「跟随环境」会用的值：所选环境的默认副本数（没设为 1）。
 * 环境下拉的数据没带 defaultReplicas 时，编辑且环境没换、任务自己没设副本数，用接口算好的 effectiveReplicas；否则按 1。
 */
function pipelineFollowEnvReplicas(envId, envs, editingJob) {
    const env = (envs || []).find(e => String(e.id) === String(envId));
    if (env && Object.prototype.hasOwnProperty.call(env, 'defaultReplicas')) {
        return env.defaultReplicas == null ? 1 : env.defaultReplicas;
    }
    if (editingJob && String(editingJob.envId) === String(envId) && editingJob.replicasSource !== 'task'
        && editingJob.effectiveReplicas != null) {
        return editingJob.effectiveReplicas;
    }
    return 1;
}

/** 副本数输入框的灰色占位「跟随环境（N）」，换环境时跟着更新 */
function bindPipelineReplicasPlaceholder(formId, envs, editingJob) {
    const form = document.getElementById(formId);
    const input = form && form.querySelector('[name="replicas"]');
    const envSelect = form && form.querySelector('[name="envId"]');
    if (!input || !envSelect) return;
    const refresh = () => {
        input.placeholder = envSelect.value
            ? t('pipeline.form.replicasFollowEnv', { n: pipelineFollowEnvReplicas(envSelect.value, envs, editingJob) })
            : t('pipeline.form.replicasFollowEnvNoEnv');
    };
    envSelect.addEventListener('change', refresh);
    refresh();
}

function bindPipelineTaskFormSuggest(formId) {
    const form = document.getElementById(formId);
    if (!form) return;
    const serviceSelect = document.getElementById('pipelineTaskServiceSelect');

    if (serviceSelect) {
        serviceSelect.addEventListener('change', function () {
            resetPipelineBranchSelect();
        });
    }
}

async function submitEditPipelineTask() {
    const form = document.getElementById('editPipelineTaskForm');
    if (!form) return;

    const jobId = parseInt(form.querySelector('[name="jobId"]')?.value, 10);
    const formData = new FormData(form);
    const payload = buildPipelineTaskPayload(formData, form);
    if (!payload || !jobId) return;

    try {
        const response = await fetch(`/api/pipeline-run/${jobId}`, {
            method: 'PUT',
            headers: { 'Content-Type': 'application/json' },
            body: JSON.stringify(payload)
        });

        let result = {};
        try {
            result = await response.json();
        } catch (e) {
            result = {};
        }

        if (!response.ok) {
            throw new Error(result.message || result.error || response.statusText || t('common.updatedFailed'));
        }

        const webhookBox = form.querySelector('[name="webhookEnabled"]');
        let webhookError = '';
        if (webhookBox && (webhookBox.checked ? '1' : '0') !== webhookBox.dataset.original) {
            try {
                await savePipelineWebhookSetting(jobId, webhookBox.checked);
            } catch (e) {
                webhookError = e.message;
            }
        }

        if (typeof window.closeModal === 'function') {
            window.closeModal();
        }
        await loadPipelineJobsView();
        notify(webhookError ? t('pipeline.msg.updatedWebhookFailed') + ': ' + webhookError : t('pipeline.msg.updated'), webhookError ? 'warning' : 'success');
    } catch (error) {
        console.error('Update pipeline task error:', error);
        notify((t('common.updatedFailed') + ': ') + error.message);
    }
}
window.submitEditPipelineTask = submitEditPipelineTask;

let pipelineRollbackContext = null;

async function showPipelineRollbackModal(jobId, rowJobId) {
    if (typeof window.showModal !== 'function') {
        notify(t('pipeline.msg.dialogNotLoaded'));
        return;
    }
    const rowId = rowJobId != null ? rowJobId : jobId;
    pipelineRollbackContext = { jobId, rowId, prodEnv: false };

    window.showModal(t('pipeline.rollback.title'), `
        <div id="pipelineRollbackBox" style="padding:8px 0;color:#6b7280;">${t('pipeline.rollback.loading')}</div>
    `, null);

    try {
        const jobResp = await fetch(`/api/pipeline-run/${jobId}`);
        // 取不到任务详情就不知道是不是生产环境，不能继续（否则会跳过生产环境的二次确认）
        if (!jobResp.ok) {
            throw new Error(t('pipeline.rollback.jobLoadFailed'));
        }
        const job = await jobResp.json();
        pipelineRollbackContext.prodEnv = !!job.prodEnv;
        pipelineRollbackContext.serviceName = job.serviceName || job.taskName || '';
        pipelineRollbackContext.envName = job.envName || '';

        const response = await fetch(`/api/pipeline-run/${jobId}/rollback-candidates`);
        let candidates = [];
        if (response.ok) {
            candidates = await response.json() || [];
        } else {
            let err = {};
            try { err = await response.json(); } catch (e) { /* ignore */ }
            throw new Error(err.message || err.error || t('pipeline.rollback.loadFailed'));
        }

        const box = document.getElementById('pipelineRollbackBox');
        if (!box) return;

        const selectable = candidates.filter(c => !c.current);
        if (!selectable.length) {
            box.innerHTML = `
                <div style="color:#b45309;padding:12px 0;">
                    ${t('pipeline.rollback.none')}
                </div>
            `;
            return;
        }

        const current = candidates.find(c => c.current);
        const options = selectable.map((c, idx) => `
            <label style="display:flex;gap:10px;align-items:flex-start;padding:10px 12px;border:1px solid #e5e7eb;border-radius:8px;margin-bottom:8px;cursor:pointer;background:${idx === 0 ? '#f8fafc' : '#fff'};">
                <input type="radio" name="pipelineRollbackSource" value="${c.jobId}" ${idx === 0 ? 'checked' : ''} style="margin-top:3px;">
                <span style="flex:1;min-width:0;">
                    <div style="font-weight:600;color:#111827;word-break:break-all;">${escapeHtml(c.imageTag || c.imageFullName || '-')}</div>
                    <div style="font-size:12px;color:#6b7280;margin-top:4px;word-break:break-all;">${escapeHtml(c.imageFullName || '-')}</div>
                    <div style="font-size:12px;color:#9ca3af;margin-top:4px;">
                        ${escapeHtml(c.createTimeText || '-')} · ${escapeHtml(c.jobNumber || '')}
                    </div>
                </span>
            </label>
        `).join('');

        box.innerHTML = `
            <div style="margin-bottom:12px;font-size:13px;color:#4b5563;line-height:1.5;">
                ${t('pipeline.rollback.intro', {
                    service: '<b>' + escapeHtml(pipelineRollbackContext.serviceName || t('pipeline.rollback.currentService')) + '</b>',
                    env: '<b>' + escapeHtml(pipelineRollbackContext.envName || '-') + '</b>'
                })}
            </div>
            ${current ? `
                <div style="margin-bottom:12px;padding:10px 12px;background:#f9fafb;border:1px solid #e5e7eb;border-radius:8px;font-size:12px;color:#6b7280;">
                    ${t('pipeline.rollback.currentVersion')}<span style="color:#111827;word-break:break-all;">${escapeHtml(current.imageFullName || current.imageTag || '-')}</span>
                </div>
            ` : ''}
            <div style="margin-bottom:8px;font-size:13px;font-weight:600;color:#374151;">${t('pipeline.rollback.selectTarget')}</div>
            <div style="max-height:280px;overflow:auto;padding-right:4px;">${options}</div>
            ${pipelineRollbackContext.prodEnv ? `
                <label style="display:flex;align-items:center;gap:8px;margin-top:14px;padding:10px 12px;background:#fff7ed;border:1px solid #fdba74;border-radius:8px;color:#9a3412;font-size:13px;">
                    <input type="checkbox" id="pipelineRollbackConfirmProd">
                    <span>${t('pipeline.rollback.prodConfirm')}</span>
                </label>
            ` : ''}
            <div style="margin-top:16px;display:flex;justify-content:flex-end;gap:8px;">
                <button type="button" class="btn-secondary" onclick="window.closeModal()">${t('common.cancel')}</button>
                <button type="button" class="btn-primary" onclick="window.submitPipelineRollback(this)">${t('pipeline.rollback.confirm')}</button>
            </div>
        `;
        const footer = document.querySelector('#modalContainer .modal-footer');
        if (footer) {
            footer.style.display = 'none';
        }
    } catch (error) {
        const box = document.getElementById('pipelineRollbackBox');
        if (box) {
            box.innerHTML = `<div style="color:#dc2626;">${escapeHtml(error.message || t('common.loadFailed'))}</div>`;
        } else {
            notify(error.message || t('common.loadFailed'));
        }
    }
}
window.showPipelineRollbackModal = showPipelineRollbackModal;

/** 确认回滚；button 是弹窗里的「确认回滚」按钮，请求进行中禁用它，同一任务不重复提交 */
async function submitPipelineRollback(button) {
    return runExclusive('pipeline-rollback:' + (pipelineRollbackContext && pipelineRollbackContext.jobId), async () => {
        if (!pipelineRollbackContext || !pipelineRollbackContext.jobId) {
            notify(t('pipeline.rollback.contextLost'));
            return;
        }
        const selected = document.querySelector('input[name="pipelineRollbackSource"]:checked');
        if (!selected) {
            notify(t('pipeline.rollback.targetRequired'));
            return;
        }
        // confirmed 只在生产环境、并且勾选了确认框时为 true；后端对生产环境要求它为 true
        let confirmed = false;
        if (pipelineRollbackContext.prodEnv) {
            const confirmBox = document.getElementById('pipelineRollbackConfirmProd');
            if (!confirmBox || !confirmBox.checked) {
                notify(t('pipeline.rollback.prodConfirmRequired'));
                return;
            }
            confirmed = true;
        }

        const sourceJobId = parseInt(selected.value, 10);
        try {
            const response = await fetch(`/api/pipeline-run/${pipelineRollbackContext.jobId}/rollback`, {
                method: 'POST',
                headers: { 'Content-Type': 'application/json' },
                body: JSON.stringify({
                    sourceJobId,
                    confirmed
                })
            });
            let result = {};
            try {
                result = await response.json();
            } catch (e) {
                result = {};
            }
            if (!response.ok) {
                throw new Error(result.message || result.error || response.statusText || t('pipeline.rollback.failed'));
            }
            if (typeof window.closeModal === 'function') {
                window.closeModal();
            }
            await loadPipelineJobsView();
            pipelineListForcePollingJobId = pipelineRollbackContext.rowId;
            pipelineListForcePollingJobStarted = false;
            pipelineListForcePollingStartAt = Date.now();
            startPipelineListPolling();
        } catch (error) {
            console.error('Rollback pipeline job error:', error);
            notify((t('pipeline.rollback.failed') + ': ') + error.message);
        }
    }, button);
}
window.submitPipelineRollback = submitPipelineRollback;

/**
 * 阶段日志弹窗里的「重试」（状态行右侧的小号主色按钮）：在原记录上从这一步重新运行。
 * - 没有 pipeline:run 权限、或记录还在执行时不显示；
 * - 整条记录不能重新运行、或不能从这一步开始时按钮变灰，左边写明原因；
 * - 点了先确认，确认后在原记录上从这一步重新运行。
 */
async function loadPipelineStageRetryBar(ctx) {
    const bar = document.getElementById('pipelineStageLogRetry');
    if (!bar || !canPipeline('pipeline:run')) {
        return;
    }
    ctx.retryStep = null;
    try {
        const response = await fetch(`/api/pipeline-run/${encodeURIComponent(ctx.jobId)}/retry-options`);
        if (!response.ok) {
            throw new Error(await handleApiError(response));
        }
        const options = await response.json();
        if (window.__pipelineStageLogContext !== ctx || options.running) {
            bar.innerHTML = '';
            return;
        }
        const step = (options.steps || []).find(s => String(s.stageId) === String(ctx.stageId));
        if (options.retryable && !step) {
            bar.innerHTML = '';
            return;
        }
        const reason = !options.retryable ? options.blockedReason : (step.retryable ? null : step.reason);
        if (!reason) {
            ctx.retryStep = { order: step.order, name: step.name || ctx.stageName };
        }
        bar.innerHTML = `
            ${reason ? `<span class="pipeline-stage-retry-reason">${escapeHtml(reason)}</span>` : ''}
            <button type="button" class="btn-primary btn-sm pipeline-stage-retry-btn" title="${escapeHtml(reason || t('pipeline.retry.buttonHint'))}" ${reason ? 'disabled' : ''} onclick="window.retryPipelineFromStage(this)">${escapeHtml(t('pipeline.retry.button'))}</button>
        `;
    } catch (error) {
        bar.innerHTML = '';
        console.error('Load pipeline retry options error:', error);
    }
}

/** 确认后在原记录上从当前日志所在的步骤重新运行；请求进行中禁用按钮，同一记录不重复提交 */
async function retryPipelineFromStage(button) {
    const ctx = window.__pipelineStageLogContext;
    if (!ctx || !ctx.retryStep) {
        return;
    }
    const step = ctx.retryStep;
    return runExclusive('pipeline-retry:' + ctx.jobId, async () => {
        const ok = typeof window.confirmDialog === 'function'
            ? await window.confirmDialog(t('pipeline.retry.confirmStep', { order: step.order, name: step.name }), { title: t('pipeline.retry.confirmTitle') })
            : true;
        if (!ok) {
            return;
        }
        try {
            const response = await fetch(`/api/pipeline-run/${encodeURIComponent(ctx.jobId)}/retry`, {
                method: 'POST',
                headers: { 'Content-Type': 'application/json' },
                body: JSON.stringify({ fromStep: step.order })
            });
            let result = {};
            try {
                result = await response.json();
            } catch (e) {
                result = {};
            }
            if (!response.ok) {
                throw new Error(result.message || result.error || response.statusText || t('pipeline.retry.failed'));
            }
            stopPipelineStageLogPolling();
            if (typeof window.closeModal === 'function') {
                window.closeModal();
            }
            notify(t('pipeline.retry.started', { order: step.order }), 'success');
            if (document.getElementById('pipelineStageViewContainer') && currentPipelineJobId) {
                await loadPipelineStageView(currentPipelineJobId, pipelineStageViewPage);
                startPipelinePolling();
                return;
            }
            await loadPipelineJobsView();
            pipelineListForcePollingJobId = ctx.rowId != null ? ctx.rowId : ctx.jobId;
            pipelineListForcePollingJobStarted = false;
            pipelineListForcePollingStartAt = Date.now();
            startPipelineListPolling();
        } catch (error) {
            console.error('Retry pipeline job error:', error);
            notify((t('pipeline.retry.failed') + ': ') + error.message);
        }
    }, button);
}
window.retryPipelineFromStage = retryPipelineFromStage;

async function triggerPipelineBuild(jobId, rowJobId) {
    const rowId = rowJobId != null ? rowJobId : jobId;
    const btn = document.querySelector(`tr[data-job-id="${rowId}"] .btn-run`);
    const previousLabel = btn ? btn.textContent : t('pipeline.run.run');

    if (btn) {
        btn.disabled = true;
        btn.textContent = t('pipeline.run.running');
    }

    try {
        const response = await fetch(`/api/pipeline-run/${jobId}/build`, {
            method: 'POST'
        });

        let result = {};
        try {
            result = await response.json();
        } catch (e) {
            result = {};
        }

        if (!response.ok) {
            throw new Error(result.message || result.error || response.statusText || t('pipeline.build.failed'));
        }

        await loadPipelineJobsView();
        pipelineListForcePollingJobId = rowId;
        pipelineListForcePollingJobStarted = false;
        pipelineListForcePollingStartAt = Date.now();
        startPipelineListPolling();
    } catch (error) {
        console.error('Trigger pipeline build error:', error);
        if (btn) {
            btn.disabled = false;
            btn.textContent = previousLabel;
        }
        notify((t('pipeline.build.failed') + ': ') + error.message);
    }
}
window.triggerPipelineBuild = triggerPipelineBuild;

async function deletePipelineTask(jobId) {
    if (!await confirmDialog(t('pipeline.msg.deleteConfirm'))) return;

    try {
        const response = await fetch(`/api/pipeline-run/${jobId}`, { method: 'DELETE' });
        if (!response.ok) {
            let errText = await response.text();
            try {
                const errJson = JSON.parse(errText);
                errText = errJson.message || errJson.error || errText;
            } catch (e) { /* ignore */ }
            throw new Error(errText || t('common.deleteFailed'));
        }
        if (currentPipelineJobId === jobId) {
            currentPipelineJobId = null;
            stopPipelinePolling();
        }
        await loadPipelineJobsView();
        notify(t('common.deleteOk'));
    } catch (error) {
        notify((t('common.deleteFailed') + ': ') + error.message);
    }
}
window.deletePipelineTask = deletePipelineTask;

function resolvePipelineTaskServiceName() {
    const serviceSelect = document.getElementById('pipelineTaskServiceSelect');
    if (!serviceSelect || serviceSelect.selectedIndex <= 0) return '';
    const option = serviceSelect.options[serviceSelect.selectedIndex];
    return (option.getAttribute('data-service-name') || option.textContent.split('(')[0] || '').trim();
}

// form 传入时，按表单顺序把第一个没填的字段标红（红框 + 原因）并聚焦；不传时只弹总提示
function buildPipelineTaskPayload(formData, form) {
    const serviceId = parseInt(formData.get('serviceId'), 10);
    const envId = parseInt(formData.get('envId'), 10);
    const pipelineTemplateId = parseInt(formData.get('pipelineTemplateId'), 10);
    const branch = (formData.get('branch') || '').trim();
    const gitType = formData.get('gitType') === 'tag' ? 'tag' : 'branch';
    const taskName = resolvePipelineTaskServiceName();

    if (form && typeof clearFieldInvalid === 'function') clearFieldInvalid(form);
    const missing = [
        [!envId, '[name="envId"]', 'common.selectEnv'],
        [!taskName || !serviceId, '.searchable-select-input', 'common.selectService'],
        [!pipelineTemplateId, '[name="pipelineTemplateId"]', 'pipeline.form.templateRequired'],
        [!branch, '[name="branch"]', 'pipeline.ref.required']
    ].find(([isMissing]) => isMissing);
    if (missing) {
        const field = form ? form.querySelector(missing[1]) : null;
        if (field && typeof markFieldInvalid === 'function') {
            markFieldInvalid(field, t(missing[2]));
        }
        notify(t('pipeline.msg.formRequired'));
        return null;
    }
    // 副本数：留空传 null（跟随环境；编辑时表示改回跟随环境），始终带上这个字段
    const replicas = readReplicasInput(form ? form.querySelector('[name="replicas"]') : null);
    if (replicas === undefined) return null;

    return {
        taskName,
        serviceId,
        envId,
        pipelineTemplateId,
        branch,
        gitType,
        replicas
    };
}

async function submitCreatePipelineTask() {
    const form = document.getElementById('createPipelineTaskForm');
    if (!form) return;

    const payload = buildPipelineTaskPayload(new FormData(form), form);
    if (!payload) return;
    // 不勾「保存后立即运行」只保存任务（状态「未运行」），在列表点「运行」再开始构建
    payload.runNow = !!form.querySelector('[name="runNow"]')?.checked;

    try {
        const response = await fetch('/api/build/start', {
            method: 'POST',
            headers: { 'Content-Type': 'application/json' },
            body: JSON.stringify(payload)
        });

        let result = {};
        try {
            result = await response.json();
        } catch (e) {
            result = {};
        }

        if (!response.ok) {
            throw new Error(result.message || result.error || response.statusText || t('common.createFailed'));
        }

        if (result.jobId && form.querySelector('[name="webhookEnabled"]')?.checked) {
            try {
                await savePipelineWebhookSetting(result.jobId, true);
            } catch (e) {
                notify(t('pipeline.msg.createdWebhookFailed') + ': ' + e.message, 'warning');
            }
        }

        if (typeof window.closeModal === 'function') {
            window.closeModal();
        }

        await loadPipelineJobsView();

        if (!payload.runNow) {
            notify(t('pipeline.msg.savedNotRun', { name: result.taskName || result.jobNumber || '' }), 'success');
        } else if (result.jobId) {
            await showPipelineDetail(result.jobId);
        } else {
            notify(t('pipeline.msg.created', { name: result.taskName || result.jobNumber || '' }), 'success');
        }
    } catch (error) {
        console.error('Create pipeline task error:', error);
        notify((t('common.createFailed') + ': ') + error.message);
    }
}
window.submitCreatePipelineTask = submitCreatePipelineTask;
