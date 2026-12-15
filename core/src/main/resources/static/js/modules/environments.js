// ============================================
// 环境配置模块
// ============================================

function formatEnvType(envType, envName) {
    const normalized = String(envType || '').trim().toLowerCase();
    if (normalized === 'prod' || (!normalized && String(envName || '').trim().toLowerCase() === 'prod')) {
        return ('<span style="color:#dc2626;font-weight:600;">' + t('environments.type.prod') + '</span>');
    }
    return ('<span style="color:#2563eb;font-weight:600;">' + t('environments.type.nonprod') + '</span>');
}

const ENV_LIST_COLUMNS = 7;

/** K8s 命名空间格式，和后端 EnvController 一致：小写字母、数字和 -，以字母或数字开头和结尾，最长 63 */
const ENV_NAMESPACE_PATTERN = /^[a-z0-9]([-a-z0-9]{0,61}[a-z0-9])?$/;

/** 镜像命名空间（Harbor 项目）格式，和后端 ImageNamespace 一致：小写字母、数字，中间可用单个 . _ -，不能含 /，最长 255 */
const ENV_IMAGE_NAMESPACE_PATTERN = /^[a-z0-9]+([._-][a-z0-9]+)*$/;

/** 命名空间、镜像命名空间为空可以；填了就要符合格式。不符合时提示并返回 false */
function checkEnvNamespace(form) {
    const value = String(form.k8sNamespace.value || '').trim();
    if (value && !ENV_NAMESPACE_PATTERN.test(value)) {
        notify(t('environments.msg.namespaceInvalid'), 'error');
        form.k8sNamespace.focus();
        return false;
    }
    const image = form.imageNamespace ? String(form.imageNamespace.value || '').trim() : '';
    if (image && (image.length > 255 || !ENV_IMAGE_NAMESPACE_PATTERN.test(image))) {
        notify(t('environments.msg.imageNamespaceInvalid'), 'error');
        form.imageNamespace.focus();
        return false;
    }
    return true;
}

/** 表单数据：去掉镜像命名空间首尾空白（留空提交空串，修改时后端据此清空） */
function collectEnvFormData(form) {
    const data = Object.fromEntries(new FormData(form).entries());
    data.clusterId = data.clusterId ? parseInt(data.clusterId, 10) : null;
    data.imageNamespace = String(data.imageNamespace || '').trim();
    return data;
}

/** 保存成功后：镜像仓库里还没有这个项目时，接口带回提示（照常保存） */
async function notifyImageNamespaceWarning(response) {
    try {
        const saved = await response.json();
        if (saved && saved.imageNamespaceWarning) {
            notify(saved.imageNamespaceWarning, 'warning');
        }
    } catch (e) {
        // 返回体不是 JSON 时不影响保存结果
    }
}

/** 新建、编辑共用的「镜像命名空间」表单项 */
function envImageNamespaceFieldHtml(value) {
    return `
            <div class="form-item">
                <label>${t('environments.form.imageNamespace')}</label>
                <input type="text" name="imageNamespace" maxlength="255" value="${escapeHtml(value || '')}"
                       placeholder="${escapeHtml(t('environments.form.imageNamespacePlaceholder'))}">
                <small style="color:#6b7280;">${t('environments.form.imageNamespaceHint')}</small>
            </div>`;
}

// 加载环境列表（表格）
async function loadEnvironments() {
    const envList = document.getElementById('envList');
    if (!envList) return;
    
    // 空数组照常显示空表、失败显示原因，不拿下拉框用的缓存 mockEnvs 充数；拿到结果顺手更新缓存
    try {
        const response = await fetch('/api/env/list');
        if (!response.ok) {
            renderListLoadFailed(envList, ENV_LIST_COLUMNS, await handleApiError(response));
            return;
        }
        const envs = await response.json();
        mockEnvs = Array.isArray(envs) ? envs : [];
        renderEnvList(mockEnvs);
    } catch (error) {
        console.error('Load environments error:', error);
        renderListLoadFailed(envList, ENV_LIST_COLUMNS, error.message);
    }
}
window.loadEnvironments = loadEnvironments;

function renderEnvList(envs) {
    const envList = document.getElementById('envList');
    if (!envList) return;
    const emptyCell = '<span style="color:#9ca3af;">-</span>';
    
    if (envs.length === 0) {
        envList.innerHTML = ('<tr><td colspan="' + ENV_LIST_COLUMNS + '" style="text-align: center; padding: 40px; color: var(--text-4);">' + t('environments.empty') + '</td></tr>');
        return;
    }
    
    envList.innerHTML = envs.map(env => `
        <tr data-env-id="${env.id}">
            <td><strong>${escapeHtml(env.name || '-')}</strong></td>
            <td>
                ${env.k8sCluster ? `<div style="font-weight:600;color:#111827;">${escapeHtml(env.k8sCluster)}</div>` : emptyCell}
                ${env.clusterServer ? `<div style="margin-top:4px;font-size:12px;color:#9ca3af;" title="${escapeHtml(env.clusterServer)}">${escapeHtml(env.clusterServer)}</div>` : ''}
            </td>
            <td>${env.k8sNamespace ? escapeHtml(env.k8sNamespace) : emptyCell}</td>
            <td data-col="image-namespace">${env.imageNamespace
                ? escapeHtml(env.imageNamespace)
                : `<span class="text-muted" data-inherited style="color:#9ca3af;" title="${escapeHtml(t('environments.table.imageNamespaceInherited'))}">${escapeHtml(env.effectiveImageNamespace || env.k8sNamespace || env.name || '-')}</span>`}</td>
            <td style="white-space:nowrap;">${formatEnvType(env.envType, env.name)}</td>
            <td>${env.status === 1 ? ('<span class="status-tag is-on">' + t('common.enabled') + '</span>') : ('<span class="status-tag is-off">' + t('common.disabled') + '</span>')}</td>
            <td>
                ${hasPermission('env:manage') ? renderRowActions(
                    `<button class="btn-edit env-edit-btn" data-env-id="${env.id}">${t('common.modify')}</button>`,
                    [{ label: t('common.delete'), fn: 'deleteEnv', args: [env.id], tone: 'danger' }]
                ) : '<span style="color:#9ca3af;">-</span>'}
            </td>
        </tr>
    `).join('');
}

// 显示添加环境模态框
async function showCreateEnvModal() {
    const content = `
        <form id="createEnvForm">
            <div class="form-item">
                <label>${t('environments.form.name')}${REQUIRED_MARK}</label>
                <input type="text" name="name" placeholder="${t('environments.form.namePlaceholder')}" required>
            </div>
            <div class="form-item">
                <label>${t('environments.form.cluster')}</label>
                <select name="clusterId" id="envClusterId">
                    <option value="">${t('environments.form.selectCluster')}</option>
                </select>
            </div>
            <div class="form-item">
                <label>${t('environments.form.namespace')}</label>
                <input type="text" name="k8sNamespace">
            </div>${envImageNamespaceFieldHtml('')}
            <div class="form-item">
                <label>${t('environments.form.type')}${REQUIRED_MARK}</label>
                <select name="envType" required>
                    <option value="nonprod" selected>${t('environments.type.nonprod')}</option>
                    <option value="prod">${t('environments.type.prod')}</option>
                </select>
            </div>
        </form>
    `;
    
    showModal(t('environments.form.createTitle'), content, async () => {
        const form = document.getElementById('createEnvForm');
        if (!checkEnvNamespace(form)) return;
        const data = collectEnvFormData(form);
        
        try {
            const response = await fetch('/api/env/create', {
                method: 'POST',
                headers: { 'Content-Type': 'application/json' },
                body: JSON.stringify(data)
            });
            
            if (response.ok) {
                notify(t('common.createOk'));
                await notifyImageNamespaceWarning(response);
                loadEnvironments();
                loadEnvs();
                closeModal();
            } else {
                notify(t('common.createFailed') + ': ' + await handleApiError(response), 'error');
            }
        } catch (error) {
            notify(t('common.createFailed') + ': ' + error.message, 'error');
        }
    }, { size: 'md' });
    if (typeof loadClustersForSelect === 'function') {
        await loadClustersForSelect();
    }
}
window.showCreateEnvModal = showCreateEnvModal;

// 编辑环境
async function editEnv(id) {
    try {
        const response = await fetch(`/api/env/${id}`);
        if (!response.ok) {
            throw new Error(t('environments.msg.detailFailed'));
        }

        const env = await response.json();
        if (!env) {
            throw new Error(t('environments.msg.notFound'));
        }

        const content = `
            <form id="editEnvForm">
                <div class="form-item">
                    <label>${t('environments.form.name')}${REQUIRED_MARK}</label>
                    <input type="text" name="name" value="${escapeHtml(env.name || '')}" required>
                </div>
                <div class="form-item">
                    <label>${t('environments.form.cluster')}</label>
                    <select name="clusterId" id="envClusterId">
                        <option value="">${t('environments.form.selectCluster')}</option>
                    </select>
                </div>
                <div class="form-item">
                    <label>${t('environments.form.namespace')}</label>
                    <input type="text" name="k8sNamespace" value="${escapeHtml(env.k8sNamespace || '')}">
                </div>${envImageNamespaceFieldHtml(env.imageNamespace)}
                <div class="form-item">
                    <label>${t('environments.form.type')}${REQUIRED_MARK}</label>
                    <select name="envType" required>
                        <option value="nonprod" ${String(env.envType || '').toLowerCase() !== 'prod' ? 'selected' : ''}>${t('environments.type.nonprod')}</option>
                        <option value="prod" ${String(env.envType || '').toLowerCase() === 'prod' ? 'selected' : ''}>${t('environments.type.prod')}</option>
                    </select>
                </div>
                <div class="form-item">
                    <label>${t('common.status')}</label>
                    <select name="status">
                        <option value="1" ${env.status === 1 ? 'selected' : ''}>${t('common.enabled')}</option>
                        <option value="0" ${env.status === 0 ? 'selected' : ''}>${t('common.disabled')}</option>
                    </select>
                </div>
            </form>
        `;

        showModal(t('environments.form.editTitle'), content, async () => {
            const form = document.getElementById('editEnvForm');
            if (!checkEnvNamespace(form)) return;
            const data = collectEnvFormData(form);
            data.status = parseInt(data.status, 10);

            try {
                const updateResp = await fetch(`/api/env/${id}`, {
                    method: 'PUT',
                    headers: { 'Content-Type': 'application/json' },
                    body: JSON.stringify(data)
                });

                if (!updateResp.ok) {
                    throw new Error(await handleApiError(updateResp));
                }

                notify(t('common.updateOk'));
                await notifyImageNamespaceWarning(updateResp);
                await loadEnvironments();
                if (typeof loadEnvs === 'function') {
                    await loadEnvs();
                }
                closeModal();
            } catch (error) {
                notify(t('common.updateFailed') + ': ' + error.message, 'error');
            }
        }, { size: 'md' });
        if (typeof loadClustersForSelect === 'function') {
            await loadClustersForSelect(env.clusterId);
        }
    } catch (error) {
        notify((t('environments.msg.loadFailed') + ': ') + error.message);
    }
}
window.editEnv = editEnv;

// 删除环境
async function deleteEnv(id) {
    if (!await confirmDialog(t('environments.msg.deleteConfirm'))) return;
    try {
        const response = await fetch(`/api/env/${id}`, { method: 'DELETE' });
        if (response.ok) {
            notify(t('common.deleteOk'));
            // loadEnvironments 会顺手更新缓存，之后再刷新各处的环境下拉框
            await loadEnvironments();
            loadEnvs();
        } else {
            notify(t('common.deleteFailed') + ': ' + await handleApiError(response), 'error');
        }
    } catch (error) {
        notify(t('common.deleteFailed') + ': ' + error.message, 'error');
    }
}
window.deleteEnv = deleteEnv;

function bindEnvActions() {
    const envSection = document.getElementById('environments-section');
    if (!envSection || envSection.dataset.bound === 'true') {
        return;
    }

    envSection.addEventListener('click', function (event) {
        const editBtn = event.target.closest('.env-edit-btn');
        if (editBtn) {
            event.preventDefault();
            event.stopPropagation();
            const id = parseInt(editBtn.getAttribute('data-env-id'), 10);
            if (!isNaN(id)) {
                window.editEnv(id);
            }
            return;
        }
    });

    envSection.dataset.bound = 'true';
}
window.bindEnvActions = bindEnvActions;

if (document.readyState === 'loading') {
    document.addEventListener('DOMContentLoaded', bindEnvActions);
} else {
    bindEnvActions();
}


