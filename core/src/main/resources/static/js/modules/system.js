// ============================================
// 系统设置模块（组件、Pipeline）
// ============================================

// ============================================
// 标签页切换功能
// ============================================

/** 扩展页面标签页的加载函数：tabName -> fn(sectionElement) */
const configTabLoaders = {};

function registerConfigTabLoader(tabName, loader) {
    if (tabName && typeof loader === 'function') {
        configTabLoaders[tabName] = loader;
    }
}
window.registerConfigTabLoader = registerConfigTabLoader;

/** 撤销登记（扩展加载失败回滚时用）；只在仍是同一个函数时删除 */
function unregisterConfigTabLoader(tabName, loader) {
    if (tabName && (!loader || configTabLoaders[tabName] === loader)) {
        delete configTabLoaders[tabName];
    }
}
window.unregisterConfigTabLoader = unregisterConfigTabLoader;

/** 合并掉的旧页签：旧页签名 -> 新页签名。旧地址 /<path>#<旧页签> 打开新页签，地址不改，由新页签按它定位到对应分块 */
const configTabAliases = {};

function registerConfigTabAlias(oldTabName, tabName) {
    if (oldTabName && tabName) {
        configTabAliases[oldTabName] = tabName;
    }
}
window.registerConfigTabAlias = registerConfigTabAlias;

/** 地址里的页签名换成实际的页签名（没有登记别名时原样返回） */
function resolveConfigTab(tabName) {
    return configTabAliases[tabName] || tabName;
}
window.resolveConfigTab = resolveConfigTab;

// 系统/配置区标签页切换（CI/CD 配置、凭据，以及扩展提供的配置页）
function showConfigTab(tabName, element) {
    try {
        const scope = (element && element.closest('.content-section'))
            || document.querySelector('.content-section.active')
            || document.getElementById('pipeline-config-section');
        if (!scope) return;

        scope.querySelectorAll('.tab-buttons > .tab-btn').forEach(btn => btn.classList.remove('active'));
        scope.querySelectorAll('.config-panel').forEach(panel => panel.classList.remove('active'));
    
        if (element) {
            element.classList.add('active');
        } else {
            const btn = scope.querySelector(`.tab-buttons > .tab-btn[data-tab="${tabName}"]`);
            if (btn) btn.classList.add('active');
        }
        
        const panel = scope.querySelector('#' + tabName + '-config') || document.getElementById(tabName + '-config');
        if (panel) {
            panel.classList.add('active');
        } else {
            console.error('Panel not found:', tabName + '-config');
        }
    
        switch(tabName) {
        case 'component':
                if (typeof window.loadComponents === 'function') {
                    window.loadComponents();
            }
            break;
        case 'keychain':
                if (typeof window.loadCredentials === 'function') {
                    window.loadCredentials();
                }
            break;
        case 'pipeline-mgmt':
                if (typeof window.loadPipelines === 'function') {
                    window.loadPipelines();
                }
            break;
        case 'template':
                const firstTemplateBtn = scope.querySelector('.template-tab-btn[data-template-type="dockerfile"]');
                if (typeof window.showTemplateTab === 'function') {
                    window.showTemplateTab('dockerfile', firstTemplateBtn);
                } else if (typeof window.loadDockerfileTemplates === 'function') {
                    window.loadDockerfileTemplates();
                }
            break;
        case 'step-def':
                if (typeof window.loadStepDefs === 'function') {
                    window.loadStepDefs();
            }
            break;
        default:
                // 扩展追加到配置页的页签通过 registerConfigTabLoader 注册加载函数
                if (configTabLoaders[tabName]) {
                    configTabLoaders[tabName](scope);
                }
                break;
        }
    } catch (error) {
        console.error('Error in showConfigTab:', error);
        notify((t('system.msg.tabFailed') + ': ') + error.message);
    }
}
window.showConfigTab = showConfigTab;

// 模版管理子标签页切换
function showTemplateTab(templateType, element) {
    const scope = (element && element.closest('.content-section'))
        || document.getElementById('pipeline-config-section')
        || document.querySelector('.content-section.active');
    if (!scope) return;

    scope.querySelectorAll('.template-tab-btn').forEach(btn => btn.classList.remove('active'));
    scope.querySelectorAll('.template-sub-panel').forEach(panel => panel.classList.remove('active'));

    if (element) {
        element.classList.add('active');
    }

    const panelMap = {
        dockerfile: 'dockerfile-template-panel',
        deployment: 'deployment-template-panel',
        service: 'service-template-panel'
    };
    const panel = document.getElementById(panelMap[templateType]);
    if (panel) {
        panel.classList.add('active');
    }

    switch (templateType) {
        case 'deployment':
            if (typeof window.loadDeploymentTemplates === 'function') {
                window.loadDeploymentTemplates();
            }
            if (typeof window.wireTemplateAddButtons === 'function') {
                window.wireTemplateAddButtons();
            }
            break;
        case 'dockerfile':
            if (typeof window.loadDockerfileTemplates === 'function') {
                window.loadDockerfileTemplates();
            }
            if (typeof window.wireTemplateAddButtons === 'function') {
                window.wireTemplateAddButtons();
            }
            break;
        case 'service':
            if (typeof window.loadServiceTemplates === 'function') {
                window.loadServiceTemplates();
            }
            if (typeof window.wireTemplateAddButtons === 'function') {
                window.wireTemplateAddButtons();
            }
            break;
    }
}
window.showTemplateTab = showTemplateTab;

// 模版列表加载由 template.js 提供

// ============================================
// 组件管理功能
// ============================================

// 组件类型：列表显示、添加 / 编辑下拉共用；registry=true 的是镜像仓库类组件
const COMPONENT_TYPES = [
    { value: 'gitlab', label: 'GitLab' },
    { value: 'github', label: 'GitHub' },
    { value: 'git', get label() { return t('system.component.typeGenericGit'); } },
    { value: 'harbor', label: 'Harbor', registry: true },
    { value: 'registry_v2', get label() { return t('system.component.typeRegistryV2'); }, registry: true },
    { value: 'nexus', label: 'Nexus' },
    { value: 'sonarqube', label: 'SonarQube' },
    { value: 'k8s', label: 'K8s' },
    { value: 'other', get label() { return t('system.component.typeOther'); } }
];

/**
 * 登记一种由扩展提供的组件类型（例如企业版的配置中心）：{ value, label, urlHint?, urlPlaceholder?, authFields?, rowActions? }。
 * - label、urlHint、urlPlaceholder 是已翻译的文字，可以写成 getter 随语言变化；
 * - authFields：按认证类型声明手动填写认证时多出的输入框，{ <认证类型>: [{ name, label, placeholder?, hint?, required? }] }，
 *   值存进 authConfig[name]，见 renderComponentAuthFields；
 * - rowActions：组件列表里该类型的行多出的按钮，[{ label, fn }]，点击调用 window[fn](组件 id)，见 componentRowActionsHtml；
 * - 插在「其他」之前，按注册顺序；value 已存在（内置或已注册）时忽略；
 * - 后端的连通性测试由 ComponentTypeProvider 实现。
 */
function registerComponentType(type) {
    if (!type || !type.value || COMPONENT_TYPES.some(o => o.value === type.value)) {
        return;
    }
    const otherIndex = COMPONENT_TYPES.findIndex(o => o.value === 'other');
    COMPONENT_TYPES.splice(otherIndex < 0 ? COMPONENT_TYPES.length : otherIndex, 0, type);
}
window.registerComponentType = registerComponentType;

function findComponentType(type) {
    return COMPONENT_TYPES.find(o => o.value === type);
}

function componentTypeLabel(type) {
    const item = findComponentType(type);
    return item ? item.label : (type || '-');
}

function isRegistryComponentType(type) {
    return COMPONENT_TYPES.some(o => o.value === type && o.registry);
}

function componentTypeOptionsHtml(selected) {
    const html = COMPONENT_TYPES.map(o =>
        `<option value="${escapeHtml(o.value)}"${o.value === selected ? ' selected' : ''}>${escapeHtml(o.label)}</option>`
    ).join('');
    // 组件类型没有登记（例如扩展已停用）：保留原值，保存时不会被改成 GitLab
    if (selected && !COMPONENT_TYPES.some(o => o.value === selected)) {
        return html + keptOptionHtml(selected, selected, 'unknown');
    }
    return html;
}

// 访问地址下方的提示：随组件类型变化；扩展注册的类型用自带的提示
function componentUrlHint(type) {
    const key = {
        harbor: 'system.component.urlHintHarbor',
        registry_v2: 'system.component.urlHintRegistryV2',
        git: 'system.component.urlHintGenericGit'
    }[type];
    if (key) return t(key);
    const item = findComponentType(type);
    return (item && item.urlHint) || '';
}

// 访问地址输入框的占位示例：镜像仓库类型给仓库地址的例子，扩展注册的类型用自带的示例，其余沿用通用示例
function componentUrlPlaceholder(type) {
    const key = {
        harbor: 'system.component.urlPlaceholderHarbor',
        registry_v2: 'system.component.urlPlaceholderRegistryV2',
        git: 'system.component.urlPlaceholderGenericGit'
    }[type];
    if (key) return t(key);
    const item = findComponentType(type);
    return (item && item.urlPlaceholder) || t('system.component.urlPlaceholder');
}

// 扩展为某个组件类型登记的行按钮（registerComponentType 的 rowActions）：排在「检测」之后、「编辑」之前。
// fn 只接受函数名（拼进 onclick），不合法的跳过
function componentRowActionsHtml(component) {
    const item = findComponentType(component.type);
    const actions = item && Array.isArray(item.rowActions) ? item.rowActions : [];
    return actions
        .filter(a => a && /^[A-Za-z_$][\w$]*$/.test(String(a.fn || '')))
        .map(a => `<button class="btn-secondary" onclick="window.${/* html-safe: 已校验为函数名 */ a.fn}(${Number(component.id)})">${escapeHtml(a.label || a.fn)}</button>`)
        .join('');
}

// 扩展为某个组件类型 + 认证类型声明的额外认证字段（registerComponentType 的 authFields），没有时为空数组
function componentAuthFields(type, authType) {
    const item = findComponentType(type);
    const fields = item && item.authFields && item.authFields[authType];
    return Array.isArray(fields) ? fields.filter(f => f && f.name) : [];
}

/**
 * 在认证字段区（#authConfigFields）末尾按当前组件类型 + 认证类型渲染额外认证字段，换掉上一次渲染的。
 * values 给出时按它回填（编辑），否则保留输入框里已填的值；没有登记时什么都不加。
 */
function renderComponentAuthFields(form, values) {
    const container = form && form.querySelector('#authConfigFields');
    const typeSelect = form && form.querySelector('select[name="type"]');
    const authTypeSelect = form && form.querySelector('#authTypeSelect');
    if (!container || !typeSelect || !authTypeSelect) return;
    const current = {};
    container.querySelectorAll('[data-auth-extra] input').forEach(input => { current[input.name] = input.value; });
    container.querySelectorAll('[data-auth-extra]').forEach(el => el.remove());
    const source = values || current;
    const html = componentAuthFields(typeSelect.value, authTypeSelect.value).map(f => `
            <div class="form-item" data-auth-extra>
                <label>${escapeHtml(f.label || f.name)}${f.required ? REQUIRED_MARK : ''}</label>
                <input type="text" name="${escapeHtml(f.name)}" value="${escapeHtml(source[f.name] == null ? '' : String(source[f.name]))}" placeholder="${escapeHtml(f.placeholder || '')}"${f.required ? ' required' : ''}>
                ${f.hint ? `<small style="color:#6b7280;">${escapeHtml(f.hint)}</small>` : ''}
            </div>`).join('');
    container.insertAdjacentHTML('beforeend', html);
}

/**
 * 保存前处理额外认证字段：关联凭据或没有登记时原样返回 authData；
 * 必填项为空时标红并返回 null（不提交）；否则把值（去掉首尾空格）并入 authData.authConfig。
 */
function applyComponentAuthFields(form, authData) {
    if (!authData || !authData.authConfig) return authData;
    const formData = new FormData(form);
    const fields = componentAuthFields(formData.get('type'), authData.authType);
    clearFieldInvalid(form);
    for (const f of fields) {
        const value = String(formData.get(f.name) || '').trim();
        if (f.required && !value) {
            markFieldInvalid(form.querySelector(`#authConfigFields input[name="${CSS.escape(f.name)}"]`),
                t('common.required'));
            return null;
        }
        authData.authConfig[f.name] = value;
    }
    return authData;
}

function bindComponentUrlHint(form) {
    if (!form) return;
    const typeSelect = form.querySelector('select[name="type"]');
    const hint = form.querySelector('.component-url-hint');
    if (!typeSelect || !hint) return;
    const urlInput = form.querySelector('input[name="url"]');
    const update = () => {
        hint.textContent = componentUrlHint(typeSelect.value);
        if (urlInput) urlInput.placeholder = componentUrlPlaceholder(typeSelect.value);
    };
    typeSelect.addEventListener('change', update);
    update();
}

// 默认镜像仓库：仅镜像仓库类组件有「默认」标记和「设为默认」按钮
let registryCapabilities = null;

async function loadRegistryCapabilities() {
    try {
        const response = await fetch('/api/registry/capabilities');
        registryCapabilities = response.ok ? await response.json() : null;
    } catch (error) {
        registryCapabilities = null;
    }
}

async function setDefaultRegistry(id) {
    try {
        const response = await fetch('/api/registry/default', {
            method: 'PUT',
            headers: { 'Content-Type': 'application/json' },
            body: JSON.stringify({ componentId: id })
        });
        if (response.ok) {
            notify(t('system.component.defaultSet'));
            window.loadComponents();
        } else {
            const errorMessage = await (typeof window.handleApiError === 'function' ? window.handleApiError(response) : response.text());
            notify((t('common.updatedFailed') + ': ') + errorMessage);
        }
    } catch (error) {
        notify((t('common.updatedFailed') + ': ') + error.message);
    }
}
window.setDefaultRegistry = setDefaultRegistry;

// 加载组件列表
async function loadComponents() {
    const componentList = document.getElementById('componentList');
    if (!componentList) return;
    
    try {
        const [response] = await Promise.all([fetch('/api/component/list'), loadRegistryCapabilities()]);
        if (response.ok) {
            const components = await response.json();
            if (components && components.length > 0) {
                // 先渲染列表，显示"检测中..."
                renderComponentList(components);
                // 然后异步检测每个组件的连接状态
                checkAllComponents(components);
                return;
            }
        } else {
            renderListLoadFailed(componentList, 6, await handleApiError(response));
            return;
        }
    } catch (error) {
        console.error('Load components error:', error);
        renderListLoadFailed(componentList, 6, error.message);
        return;
    }
    
    componentList.innerHTML = ('<tr><td colspan="6" style="text-align: center; padding: 40px; color: var(--text-4);">' + t('system.component.empty') + '</td></tr>');
}
window.loadComponents = loadComponents;

// 检测所有组件的连接状态（批量接口，服务端并行检测）
async function checkAllComponents(components) {
    if (!components || components.length === 0) return;

    try {
        const ids = components.map(c => c.id);
        const response = await fetch('/api/component/test/batch', {
            method: 'POST',
            headers: { 'Content-Type': 'application/json' },
            body: JSON.stringify(ids)
        });

        if (!response.ok) {
            throw new Error(t('system.component.batchCheckFailed'));
        }

        const results = await response.json();
        components.forEach(component => {
            const result = results[String(component.id)];
            updateComponentStatus(component.id, result ? result.success : false);
        });
    } catch (error) {
        console.error('Batch check components error:', error);
        components.forEach(component => updateComponentStatus(component.id, false));
    }
}

// 更新组件状态显示
function updateComponentStatus(componentId, isAvailable) {
    // 通过 data-component-id 属性查找状态单元格
    const statusCell = document.querySelector(`td[data-component-id="${componentId}"]`);
    if (!statusCell) {
        console.warn(`Status cell not found for component ${componentId}`);
        return;
    }
    
    // 只显示检测状态：可用 或 不可用
    if (isAvailable) {
        statusCell.innerHTML = ('<span style="color: #059669; font-size: 14px;">' + t('system.component.available') + '</span>');
    } else {
        statusCell.innerHTML = ('<span style="color: #dc2626; font-size: 14px;">' + t('system.component.unavailable') + '</span>');
    }
}

// 渲染组件列表
function renderComponentList(components) {
    const componentList = document.getElementById('componentList');
    if (!componentList) return;
    
    if (components.length === 0) {
        componentList.innerHTML = ('<tr><td colspan="6" style="text-align: center; padding: 40px; color: var(--text-4);">' + t('system.component.empty') + '</td></tr>');
        return;
    }
    
    componentList.innerHTML = components.map(component => {
        const componentTypeText = componentTypeLabel(component.type);
        const isRegistry = isRegistryComponentType(component.type);
        const isDefaultRegistry = isRegistry && registryCapabilities
            && String(registryCapabilities.componentId) === String(component.id);
        const defaultBadge = isDefaultRegistry
            ? ` <span class="status-tag is-on">${t('system.component.defaultBadge')}</span>`
            : '';
        // 「状态」列是连通检测结果，停用要单独标出来，否则看不出组件没生效
        const disabledBadge = component.status === 0
            ? ` <span class="status-tag is-off">${t('common.disabled')}</span>`
            : '';
        const setDefaultButton = isRegistry && !isDefaultRegistry && component.status !== 0
            ? `<button class="btn-secondary" onclick="window.setDefaultRegistry(${component.id})" style="margin-right: 5px;">${t('system.component.setDefault')}</button>`
            : '';
        const authTypeText = {
            'api_key': t('system.component.authApiKey'),
            'username_password': t('system.component.authPassword'),
            'token': 'Token',
            'oauth': 'OAuth',
            'kubeconfig': t('system.component.authKubeconfig'),
            'ssh_key': t('system.component.authSshKey'),
            'none': t('keychain.authType.none')
        }[component.authType] || component.authType;
        const authDisplay = component.credentialName
            ? `${t('system.component.keychain')}: ${component.credentialName}`
            : authTypeText;
        
        return `
            <tr>
                <td>${escapeHtml(component.name)}${defaultBadge}${disabledBadge}</td>
                <td>${escapeHtml(componentTypeText)}</td>
                <td title="${escapeHtml(component.url || '')}">${escapeHtml(component.url || '-')}</td>
                <td>${escapeHtml(authDisplay)}</td>
                <td data-component-id="${component.id}">
                    <span style="color: #6b7280; font-size: 14px;">${t('system.component.checking')}</span>
                </td>
                <td>
                    ${renderRowActions(`<button class="btn-secondary" onclick="window.testComponent(${component.id})">${t('system.component.check')}</button>
                    ${setDefaultButton}
                    ${/* html-safe: componentRowActionsHtml 已转义 */ componentRowActionsHtml(component)}
                    <button class="btn-edit" onclick="window.editComponent(${component.id})">${t('common.modify')}</button>`,
                        [{ label: t('common.delete'), fn: 'deleteComponent', args: [component.id], tone: 'danger' }])}
                </td>
            </tr>
        `;
    }).join('');
}
window.renderComponentList = renderComponentList;

// 显示添加组件模态框
function showAddComponentModal() {
    if (typeof window.showModal !== 'function') {
        console.error('showModal function not available');
        notify(t('system.msg.modalNotLoaded'));
        return;
    }
    
    const content = `
        <form id="createComponentForm">
            <div class="form-item">
                <label>${t('system.component.name')}${REQUIRED_MARK}</label>
                <input type="text" name="name" placeholder="${t('system.component.namePlaceholder')}" required>
            </div>
            <div class="form-item">
                <label>${t('system.component.type')}${REQUIRED_MARK}</label>
                <select name="type" required>
                    <option value="">${t('system.component.selectType')}</option>
                    ${componentTypeOptionsHtml('')}
                </select>
            </div>
            <div class="form-item">
                <label>${t('system.component.url')}${REQUIRED_MARK}</label>
                <input type="text" name="url" placeholder="${t('system.component.urlPlaceholder')}" required>
                <small class="component-url-hint" style="color:#6b7280;display:block;margin-top:4px;"></small>
            </div>
            ${typeof window.buildComponentCredentialField === 'function' ? window.buildComponentCredentialField() : ''}
            <div class="form-item">
                <label>${t('common.description')}</label>
                <textarea name="description" rows="3" placeholder="${t('system.component.descriptionPlaceholder')}"></textarea>
            </div>
        </form>
    `;
    
    window.showModal(t('system.component.createTitle'), content, async () => {
        const form = document.getElementById('createComponentForm');
        const formData = new FormData(form);
        const authData = applyComponentAuthFields(form, typeof window.collectComponentAuthData === 'function'
            ? window.collectComponentAuthData(form) : {});
        if (!authData) return;
        
        const data = {
            name: formData.get('name'),
            type: formData.get('type'),
            url: formData.get('url'),
            description: formData.get('description') || '',
            ...authData
        };
        
        try {
            const response = await fetch('/api/component/create', {
                method: 'POST',
                headers: { 'Content-Type': 'application/json' },
                body: JSON.stringify(data)
            });
            
            if (response.ok) {
                notify(t('common.createOk'));
                window.loadComponents();
                window.closeModal();
            } else {
                const errorMessage = await (typeof window.handleApiError === 'function' ? window.handleApiError(response) : response.text());
                notify((t('common.createFailed') + ': ') + errorMessage);
            }
        } catch (error) {
            console.error('Create component error:', error);
            notify((t('common.createFailed') + ': ') + (error.message || t('common.networkError')));
        }
    });

    setTimeout(() => {
        bindComponentUrlHint(document.getElementById('createComponentForm'));
        if (typeof window.initComponentCredentialSelect === 'function') {
            const typeSelect = document.querySelector('#createComponentForm select[name="type"]');
            window.initComponentCredentialSelect(typeSelect ? typeSelect.value : '', '');
            if (typeSelect) {
                typeSelect.addEventListener('change', () => {
                    window.initComponentCredentialSelect(typeSelect.value, '');
                    renderComponentAuthFields(typeSelect.closest('form'));
                });
            }
        }
        if (typeof window.updateAuthConfigFields === 'function') {
            window.updateAuthConfigFields();
        }
    }, 50);
}
window.showAddComponentModal = showAddComponentModal;

// 更新认证配置字段
function updateAuthConfigFields() {
    const authTypeSelect = document.getElementById('authTypeSelect');
    if (!authTypeSelect) return;
    
    const authType = authTypeSelect.value;
    const authConfigFields = document.getElementById('authConfigFields');
    if (!authConfigFields) return;
    
    let fieldsHtml = '';
    
    if (authType === 'api_key') {
        fieldsHtml = `
            <div class="form-item">
                <label>${t('system.component.authApiKey')}${REQUIRED_MARK}</label>
                <input type="text" name="apiKey" placeholder="${t('system.component.apiKeyPlaceholder')}" required>
            </div>
        `;
    } else if (authType === 'username_password') {
        fieldsHtml = `
            <div class="form-item">
                <label>${t('system.component.username')}${REQUIRED_MARK}</label>
                <input type="text" name="username" placeholder="${t('system.component.usernamePlaceholder')}" required>
            </div>
            <div class="form-item">
                <label>${t('system.component.password')}${REQUIRED_MARK}</label>
                <input type="password" name="password" placeholder="${t('system.component.passwordPlaceholder')}" required>
            </div>
        `;
    } else if (authType === 'token') {
        fieldsHtml = `
            <div class="form-item">
                <label>Token${REQUIRED_MARK}</label>
                <input type="text" name="token" placeholder="${t('system.component.tokenPlaceholder')}" required>
            </div>
        `;
    } else if (authType === 'oauth') {
        fieldsHtml = `
            <div class="form-item">
                <label>Client ID${REQUIRED_MARK}</label>
                <input type="text" name="clientId" placeholder="${t('system.component.clientIdPlaceholder')}" required>
            </div>
            <div class="form-item">
                <label>Client Secret${REQUIRED_MARK}</label>
                <input type="password" name="clientSecret" placeholder="${t('system.component.clientSecretPlaceholder')}" required>
            </div>
        `;
    }
    
    authConfigFields.innerHTML = fieldsHtml;
    renderComponentAuthFields(authTypeSelect.closest('form'));
}
window.updateAuthConfigFields = updateAuthConfigFields;

// 编辑组件
async function editComponent(id) {
    try {
        const response = await fetch(`/api/component/${id}`);
        if (response.ok) {
            const component = await response.json();
            showEditComponentModal(component);
        } else {
            notify(t('common.loadFailed'));
        }
    } catch (error) {
        notify((t('common.loadFailed') + ': ') + error.message);
    }
}
window.editComponent = editComponent;

// 显示编辑组件模态框
function showEditComponentModal(component) {
    const content = `
        <form id="editComponentForm">
            <div class="form-item">
                <label>${t('system.component.name')}${REQUIRED_MARK}</label>
                <input type="text" name="name" value="${escapeHtml(component.name || '')}" required>
            </div>
            <div class="form-item">
                <label>${t('system.component.type')}${REQUIRED_MARK}</label>
                <select name="type" id="editComponentTypeSelect" required>
                    ${componentTypeOptionsHtml(component.type)}
                </select>
            </div>
            <div class="form-item">
                <label>${t('system.component.url')}${REQUIRED_MARK}</label>
                <input type="text" name="url" value="${escapeHtml(component.url || '')}" required>
                <small class="component-url-hint" style="color:#6b7280;display:block;margin-top:4px;"></small>
            </div>
            ${typeof window.buildComponentCredentialField === 'function' ? window.buildComponentCredentialField(component) : ''}
            <div class="form-item">
                <label>${t('common.status')}</label>
                <select name="status">
                    <option value="1" ${component.status !== 0 ? 'selected' : ''}>${t('common.enabled')}</option>
                    <option value="0" ${component.status === 0 ? 'selected' : ''}>${t('common.disabled')}</option>
                </select>
            </div>
            <div class="form-item">
                <label>${t('common.description')}</label>
                <textarea name="description" rows="3">${escapeHtml(component.description || '')}</textarea>
            </div>
        </form>
    `;
    
    if (typeof window.showModal !== 'function') {
        notify(t('system.msg.modalNotLoaded'));
        return;
    }
    
    window.showModal(t('system.component.editTitle'), content, async () => {
        const form = document.getElementById('editComponentForm');
        const formData = new FormData(form);
        const authData = applyComponentAuthFields(form, typeof window.collectComponentAuthData === 'function'
            ? window.collectComponentAuthData(form) : {});
        if (!authData) return;

        const data = {
            name: formData.get('name'),
            type: formData.get('type'),
            url: formData.get('url'),
            description: formData.get('description') || '',
            status: formData.get('status') === '0' ? 0 : 1,
            ...authData
        };
        
        try {
            const response = await fetch(`/api/component/${component.id}`, {
                method: 'PUT',
                headers: { 'Content-Type': 'application/json' },
                body: JSON.stringify(data)
            });
            
            if (response.ok) {
                notify(t('common.updatedOk'));
                window.loadComponents();
                window.closeModal();
            } else {
                const error = await response.json().catch(() => ({ message: t('common.unknownError') }));
                notify((t('common.updatedFailed') + ': ') + (error.message || t('common.unknownError')));
            }
        } catch (error) {
            notify((t('common.updatedFailed') + ': ') + error.message);
        }
    });

    setTimeout(() => {
        bindComponentUrlHint(document.getElementById('editComponentForm'));
        if (typeof window.initComponentCredentialSelect === 'function') {
            const typeSelect = document.getElementById('editComponentTypeSelect');
            window.initComponentCredentialSelect(component.type, component.credentialId || '');
            if (typeSelect) {
                typeSelect.addEventListener('change', () => {
                    window.initComponentCredentialSelect(typeSelect.value, '');
                    renderComponentAuthFields(typeSelect.closest('form'));
                });
            }
        }
        if (!component.credentialId && typeof window.updateAuthConfigFields === 'function') {
            const authConfig = component.authConfig || {};
            const authTypeSelect = document.getElementById('authTypeSelect');
            if (authTypeSelect) authTypeSelect.value = component.authType || '';
            window.updateAuthConfigFields();
            if (component.authType === 'api_key' && authConfig.apiKey) {
                const el = document.querySelector('#editComponentForm input[name="apiKey"]');
                if (el) el.value = authConfig.apiKey;
            }
            if (component.authType === 'username_password') {
                const u = document.querySelector('#editComponentForm input[name="username"]');
                if (u) u.value = authConfig.username || '';
            }
            if (component.authType === 'token' && authConfig.token) {
                const el = document.querySelector('#editComponentForm input[name="token"]');
                if (el) el.value = authConfig.token;
            }
            if (component.authType === 'oauth' && authConfig.clientId) {
                const el = document.querySelector('#editComponentForm input[name="clientId"]');
                if (el) el.value = authConfig.clientId;
            }
            renderComponentAuthFields(document.getElementById('editComponentForm'), authConfig);
        }
    }, 50);
}
window.showEditComponentModal = showEditComponentModal;

// 删除组件
async function deleteComponent(id) {
    if (!await confirmDialog(t('system.component.deleteConfirm'))) return;
    
    try {
        const response = await fetch(`/api/component/${id}`, { method: 'DELETE' });
        if (response.ok) {
            notify(t('common.deleteOk'));
            window.loadComponents();
        } else {
            notify(t('common.deleteFailed') + ': ' + await handleApiError(response), 'error');
        }
    } catch (error) {
        notify((t('common.deleteFailed') + ': ') + error.message);
    }
}
window.deleteComponent = deleteComponent;

// 测试组件连接（手动检测）
async function testComponent(id) {
    // 显示加载状态 - 通过查找按钮元素
    const testBtn = document.querySelector(`button[onclick*="testComponent(${id})"]`);
    const originalText = testBtn ? testBtn.textContent : t('system.component.check');
    if (testBtn) {
        testBtn.disabled = true;
        testBtn.textContent = t('system.component.checking');
    }
    
    // 更新状态显示为"检测中..."
    const statusCell = document.querySelector(`td[data-component-id="${id}"]`);
    if (statusCell) {
        statusCell.innerHTML = ('<span style="color: #6b7280; font-size: 14px;">' + t('system.component.checking') + '</span>');
    }
    
    try {
        const response = await fetch(`/api/component/${id}/test?force=true`, {
            method: 'POST',
            headers: { 'Content-Type': 'application/json' }
        });
        
        const result = await response.json();
        
        // 更新状态显示
        updateComponentStatus(id, result.success);
        
        // 显示结果提示
        if (result.success) {
            notify('✓ ' + t('system.component.testOk') + '\n\n' + result.message, 'success');
        } else {
            notify('✗ ' + t('system.component.testFailed') + '\n\n' + result.message, 'error');
        }
    } catch (error) {
        console.error('Test component error:', error);
        updateComponentStatus(id, false);
        notify((t('system.component.testError') + ': ') + (error.message || t('common.networkError')));
    } finally {
        // 恢复按钮状态
        if (testBtn) {
            testBtn.disabled = false;
            testBtn.textContent = originalText;
        }
    }
}
window.testComponent = testComponent;

// ============================================
// Pipeline 模板功能
// ============================================

// 值是步骤类型名称的文案 key（文案在 js/i18n/messages/step-def.js），显示时再翻译
const PIPELINE_CI_STEP_TYPES = {
    'checkout': 'stepdef.type.checkout',
    'test': 'stepdef.type.test',
    'code_scan': 'stepdef.type.codeScan',
    'build': 'stepdef.type.build',
    'docker_build': 'stepdef.type.dockerBuild',
    'push_image': 'stepdef.type.pushImage',
    'clean': 'stepdef.type.clean',
    'clean_workspace': 'stepdef.type.cleanWorkspace'
};
const PIPELINE_CD_STEP_TYPES = {
    'deploy': 'stepdef.type.deploy',
    'check_deploy': 'stepdef.type.checkDeploy',
    'render_template': 'stepdef.type.renderTemplate',
    'rollback': 'stepdef.type.rollback',
    'notify': 'stepdef.type.notify'
};
const PIPELINE_CI_STEP_TYPE_KEYS = Object.keys(PIPELINE_CI_STEP_TYPES);

/** selectedName：当前节点不在列表里（已删除、列表没取到）时，用它显示保留的那一项 */
function renderPipelineNodeSelectOptions(nodeType, selectedValue, selectedName) {
    const nodes = (mockNodes || []).filter(n => n.nodeType === nodeType);
    const selectedIds = Array.isArray(selectedValue)
        ? selectedValue.map(v => String(v))
        : (selectedValue != null ? [String(selectedValue)] : []);
    let html = ('<option value="">' + t('system.pipeline.nodeNone') + '</option>');
    if (nodes.length === 0) {
        html += ('<option value="" disabled>' + t('system.pipeline.noNodes') + '</option>');
    }
    nodes.forEach(n => {
        const selected = selectedIds.includes(String(n.id)) ? ' selected' : '';
        const host = n.host ? ` (${n.host})` : '';
        html += `<option value="${n.id}"${selected}>${escapeHtml(n.name)}${escapeHtml(host)}</option>`;
    });
    selectedIds.filter(id => !nodes.some(n => String(n.id) === id)).forEach(id => {
        html += keptOptionHtml(id, selectedName || t('common.optionMissing', { name: '#' + id }), selectedName ? 'unlisted' : 'missing');
    });
    return html;
}

/**
 * 「部署节点」：在哪里执行由目标集群的连接方式决定，新建和没选过的模版不显示；
 * 已经选了的继续显示（未设置连接方式的老集群还在用），可以改选或清空。
 */
function pipelineDeployNodeFieldHtml(pipeline) {
    if (pipeline.deployNodeId == null) return '';
    return `
            <div class="form-item">
                <label>${t('system.pipeline.deployNode')}</label>
                <select name="deployNodeId">${renderPipelineNodeSelectOptions('deploy', pipeline.deployNodeId, pipeline.deployNodeName)}</select>
                <small style="color:var(--text-3);display:block;margin-top:4px;">${t('system.pipeline.deployNodeHint')}</small>
            </div>`;
}

function getPipelineNodeMultiSelectState(pipeline) {
    const selectedIds = Array.isArray(pipeline.buildNodeIds) ? pipeline.buildNodeIds.map(v => String(v)) : [];
    const nodes = (mockNodes || []).filter(n => n.nodeType === 'build');
    return { selectedIds, nodes };
}

function renderPipelineBuildNodeMultiSelect(pipeline) {
    const { selectedIds, nodes } = getPipelineNodeMultiSelectState(pipeline || {});
    const selectedNodes = nodes.filter(n => selectedIds.includes(String(n.id)));
    const displayHtml = selectedNodes.length
        ? selectedNodes.map(n => {
            const host = n.host ? ` (${n.host})` : '';
            return `<span class="tag-item" data-node-id="${n.id}">
                ${escapeHtml(n.name)}${escapeHtml(host)}
                <span class="tag-item-remove" onclick="removePipelineBuildNode(event, ${escapeHtml(JSON.stringify(String(n.id)))})">×</span>
            </span>`;
        }).join('')
        : ('<span class="tag-placeholder">' + t('system.pipeline.buildNodesPlaceholder') + '</span>');
    const optionsHtml = nodes.length
        ? nodes.map(n => {
            const host = n.host ? ` (${n.host})` : '';
            const checked = selectedIds.includes(String(n.id)) ? ' checked' : '';
            return `<label class="tag-option">
                <input type="checkbox" value="${n.id}" data-name="${escapeHtml(n.name)}" data-host="${escapeHtml(n.host || '')}" onchange="togglePipelineBuildNode(this)"${checked}>
                <span>${escapeHtml(n.name)}${escapeHtml(host)}</span>
            </label>`;
        }).join('')
        : ('<div class="tag-option"><span>' + t('system.pipeline.noBuildNodes') + '</span></div>');

    return `
        <div class="tag-input-container" onclick="togglePipelineBuildNodeDropdown()">
            <div class="tag-input-display" id="pipelineBuildNodeDisplay">${displayHtml}</div>
            <span class="tag-arrow">▼</span>
        </div>
        <input type="hidden" name="buildNodeIds" id="pipelineBuildNodeIdsInput" value="${escapeHtml(selectedIds.join(','))}">
        <div class="tag-dropdown" id="pipelineBuildNodeDropdown" style="display:none;">
            ${optionsHtml}
        </div>
    `;
}

function togglePipelineBuildNodeDropdown() {
    const dropdown = document.getElementById('pipelineBuildNodeDropdown');
    if (!dropdown) return;
    const isVisible = dropdown.style.display !== 'none';
    dropdown.style.display = isVisible ? 'none' : 'block';
    if (!isVisible) {
        setTimeout(() => {
            document.addEventListener('click', function closeDropdown(e) {
                if (!dropdown.contains(e.target) && !e.target.closest('#pipelineBuildNodeMultiSelect')) {
                    dropdown.style.display = 'none';
                    document.removeEventListener('click', closeDropdown);
                }
            });
        }, 0);
    }
}
window.togglePipelineBuildNodeDropdown = togglePipelineBuildNodeDropdown;

function syncPipelineBuildNodeSelection() {
    const dropdown = document.getElementById('pipelineBuildNodeDropdown');
    const display = document.getElementById('pipelineBuildNodeDisplay');
    const input = document.getElementById('pipelineBuildNodeIdsInput');
    if (!dropdown || !display || !input) return;

    const checked = Array.from(dropdown.querySelectorAll('input[type="checkbox"]:checked'));
    input.value = checked.map(cb => cb.value).join(',');

    if (!checked.length) {
        display.innerHTML = ('<span class="tag-placeholder">' + t('system.pipeline.buildNodesPlaceholder') + '</span>');
        return;
    }

    display.innerHTML = checked.map(cb => {
        const name = cb.dataset.name || cb.value;
        const host = cb.dataset.host ? ` (${cb.dataset.host})` : '';
        return `<span class="tag-item" data-node-id="${escapeHtml(cb.value)}">
            ${escapeHtml(name)}${escapeHtml(host)}
            <span class="tag-item-remove" onclick="removePipelineBuildNode(event, ${escapeHtml(JSON.stringify(cb.value))})">×</span>
        </span>`;
    }).join('');
}

function togglePipelineBuildNode(checkbox) {
    if (!checkbox) return;
    syncPipelineBuildNodeSelection();
}
window.togglePipelineBuildNode = togglePipelineBuildNode;

function removePipelineBuildNode(event, nodeId) {
    event.stopPropagation();
    const dropdown = document.getElementById('pipelineBuildNodeDropdown');
    if (!dropdown) return;
    const checkbox = dropdown.querySelector(`input[value="${nodeId}"]`);
    if (checkbox) {
        checkbox.checked = false;
    }
    syncPipelineBuildNodeSelection();
}
window.removePipelineBuildNode = removePipelineBuildNode;

/**
 * 流水线模版表单的扩展点：其他模块（如扩展脚本）可在新建、编辑弹窗末尾加一块设置。
 * - key：标识，重复登记时后一个替换前一个
 * - available()：可选，返回 false 时不出现（如对应功能未开通）
 * - mount(holder, pipeline)：把内容画进 holder，可返回 Promise，画完之前不能保存；新建时 pipeline 为 null
 * - collect(holder)：返回要并入提交内容的字段；有问题时自己标红并返回 null，弹窗不关、不保存
 */
const pipelineFormExtensions = [];

function registerPipelineFormExtension(extension) {
    if (!extension || !extension.key || typeof extension.mount !== 'function' || typeof extension.collect !== 'function') return;
    const index = pipelineFormExtensions.findIndex(e => e.key === extension.key);
    if (index >= 0) pipelineFormExtensions.splice(index, 1, extension);
    else pipelineFormExtensions.push(extension);
}
window.registerPipelineFormExtension = registerPipelineFormExtension;

function mountPipelineFormExtensions(form, pipeline) {
    if (!form) return;
    pipelineFormExtensions.filter(e => !e.available || e.available()).forEach(extension => {
        const holder = document.createElement('div');
        holder.dataset.pipelineExtension = extension.key;
        form.appendChild(holder);
        withFilling(holder, async () => extension.mount(holder, pipeline || null))
            .catch(error => console.error('Mount pipeline form extension error:', extension.key, error));
    });
}

/** 各扩展要提交的字段；有一个没通过校验就返回 null */
function collectPipelineFormExtensions(form) {
    const extra = {};
    for (const holder of form.querySelectorAll('[data-pipeline-extension]')) {
        const extension = pipelineFormExtensions.find(e => e.key === holder.dataset.pipelineExtension);
        const part = extension ? extension.collect(holder) : {};
        if (!part) return null;
        Object.assign(extra, part);
    }
    return extra;
}

function buildPipelineNodeSectionHtml(pipeline) {
    pipeline = pipeline || {};
    return `
        <div style="border: 1px solid #bfdbfe; border-radius: 6px; padding: 16px; margin-bottom: 16px; background: #eff6ff;">
            <h4 style="margin: 0 0 12px 0; color: #1d4ed8;">${t('system.pipeline.ciPhase')}</h4>
            <div class="form-item">
                <label>${t('system.pipeline.buildNodes')}</label>
                <div id="pipelineBuildNodeMultiSelect" style="position:relative;">
                    ${renderPipelineBuildNodeMultiSelect(pipeline)}
                </div>
                <small style="color:var(--text-3);display:block;margin-top:4px;">${t('system.pipeline.buildNodesHint')}</small>
            </div>
            <div class="form-item">
                <label style="display:flex;justify-content:space-between;align-items:center;">
                    <span>${t('system.pipeline.ciSteps')}</span>
                    <button type="button" class="btn-secondary" onclick="window.addPipelineCiStep()" style="padding:4px 12px;font-size:12px;">${t('system.pipeline.addCiStep')}</button>
                </label>
                <div id="pipelineCiStepsContainer" style="border:1px solid var(--border-strong);border-radius:4px;padding:12px;background:#f9f9f9;min-height:40px;"></div>
            </div>
        </div>
        <div style="border: 1px solid #bbf7d0; border-radius: 6px; padding: 16px; background: #f0fdf4;">
            <h4 style="margin: 0 0 12px 0; color: #15803d;">${t('system.pipeline.cdPhase')}</h4>${pipelineDeployNodeFieldHtml(pipeline)}
            <div class="form-item">
                <label style="display:flex;justify-content:space-between;align-items:center;">
                    <span>${t('system.pipeline.cdSteps')}</span>
                    <button type="button" class="btn-secondary" onclick="window.addPipelineCdStep()" style="padding:4px 12px;font-size:12px;">${t('system.pipeline.addCdStep')}</button>
                </label>
                <div id="pipelineCdStepsContainer" style="border:1px solid var(--border-strong);border-radius:4px;padding:12px;background:#f9f9f9;min-height:40px;"></div>
            </div>
        </div>
        <p style="margin:12px 0 0;font-size:13px;color:#6b7280;">${t('system.pipeline.phaseHint')}</p>
        <p style="margin:6px 0 0;font-size:12px;color:#64748b;">${t('system.pipeline.overrideHint')}</p>
    `;
}

function resolvePipelineFormPhases(steps) {
    let hasCi = false;
    let hasCd = false;
    const defs = window.pipelineStepDefCache || [];
    (steps || []).forEach(step => {
        const def = defs.find(d => String(d.id) === String(step.stepTemplateId));
        if (def) {
            if (def.phase === 'cd') {
                hasCd = true;
            } else {
                hasCi = true;
            }
            return;
        }
        if (step.stepType && PIPELINE_CI_STEP_TYPE_KEYS.includes(step.stepType)) {
            hasCi = true;
        } else if (step.stepType) {
            hasCd = true;
        }
    });
    return { hasCi, hasCd };
}

function collectPipelineFormData(form) {
    const steps = window.collectPipelineSteps();
    if (steps === null) {
        return null;
    }
    if (steps.length === 0) {
        notify(t('system.pipeline.msg.noSteps'));
        return null;
    }
    const { hasCi, hasCd } = resolvePipelineFormPhases(steps);
    if (!hasCi && !hasCd) {
        notify(t('system.pipeline.msg.noSteps'));
        return null;
    }

    const pipelineType = (form.querySelector('[name="pipelineType"]')?.value || '').trim();
    if (!['ci', 'cd', 'cicd'].includes(pipelineType)) {
        notify(t('system.pipeline.msg.typeRequired'));
        return null;
    }
    if (pipelineType === 'ci' && !hasCi) {
        notify(t('system.pipeline.msg.ciNeedsCi'));
        return null;
    }
    if (pipelineType === 'cd' && !hasCd) {
        notify(t('system.pipeline.msg.cdNeedsCd'));
        return null;
    }
    if (pipelineType === 'cicd' && (!hasCi || !hasCd)) {
        notify(t('system.pipeline.msg.cicdNeedsBoth'));
        return null;
    }
    if (pipelineType === 'ci' && hasCd) {
        notify(t('system.pipeline.msg.ciHasCd'));
        return null;
    }
    if (pipelineType === 'cd' && hasCi) {
        notify(t('system.pipeline.msg.cdHasCi'));
        return null;
    }

    const buildNodeInput = form.querySelector('#pipelineBuildNodeIdsInput');
    const buildNodeIds = buildNodeInput && buildNodeInput.value
        ? buildNodeInput.value.split(',').map(v => parseInt(v, 10)).filter(v => !isNaN(v))
        : [];
    const deployNodeRaw = form.querySelector('[name="deployNodeId"]')?.value;
    const deployNodeId = deployNodeRaw ? parseInt(deployNodeRaw, 10) : null;

    if (hasCi && !buildNodeIds.length) {
        notify(t('system.pipeline.msg.buildNodeRequired'));
        return null;
    }

    const nameInput = form.querySelector('[name="name"]');
    if (!nameInput || !nameInput.value.trim()) {
        notify(t('system.pipeline.msg.nameRequired'));
        return null;
    }
    const extra = collectPipelineFormExtensions(form);
    if (!extra) return null;
    return Object.assign(extra, {
        name: nameInput.value.trim(),
        pipelineType: pipelineType,
        buildNodeIds: buildNodeIds,
        deployNodeId: deployNodeId,
        status: form.querySelector('[name="status"]')?.value === '0' ? 0 : 1,
        steps: steps
    });
}

async function initDefaultPipelineSteps() {
    const defs = await (typeof window.loadPipelineStepDefs === 'function' ? window.loadPipelineStepDefs(true) : Promise.resolve([]));
    // 默认步骤只取启用的步骤定义：已停用的在下拉框里会标「（已停用）」，不应出现在新建的模版里
    const enabledDefs = defs.filter(d => d.status === 1 || d.status == null);
    const ciDefs = enabledDefs.filter(d => d.phase === 'ci').sort((a, b) => a.id - b.id);
    const cdDefs = enabledDefs.filter(d => d.phase === 'cd').sort((a, b) => a.id - b.id);
    for (const def of ciDefs) {
        await window.addPipelineStepRef('ci', def.id);
    }
    for (const def of cdDefs) {
        await window.addPipelineStepRef('cd', def.id);
    }
}

async function loadPipelineStepsFromConfig(steps) {
    const sorted = [...steps].sort((a, b) => (a.order || 0) - (b.order || 0));
    for (const step of sorted) {
        if (step.stepTemplateId) {
            const def = (window.pipelineStepDefCache || []).find(d => d.id === step.stepTemplateId);
            const stepPhase = def ? def.phase : (PIPELINE_CI_STEP_TYPE_KEYS.includes(step.stepType) ? 'ci' : 'cd');
            await window.addPipelineStepRef(stepPhase, step.stepTemplateId, {
                parameters: step.parameters || {},
                timeoutSeconds: step.timeoutSeconds != null ? step.timeoutSeconds : null
            });
        } else if (step.stepType) {
            const phase = PIPELINE_CI_STEP_TYPE_KEYS.includes(step.stepType) ? 'ci' : 'cd';
            const def = (window.pipelineStepDefCache || []).find(d => d.stepType === step.stepType && d.phase === phase);
            if (def) {
                await window.addPipelineStepRef(phase, def.id, {
                    parameters: step.parameters || {},
                    timeoutSeconds: step.timeoutSeconds != null ? step.timeoutSeconds : null
                });
            } else {
                // 找不到对应的步骤定义：照样加一行并标「（已不存在）」，保存时拦下，不悄悄丢掉
                await window.addPipelineStepRef(phase, null, null, step.stepType);
            }
        }
    }
}

// 加载Pipeline列表
async function loadPipelines() {
    const pipelineList = document.getElementById('pipelineList');
    if (!pipelineList) {
        console.warn('Pipeline list container not found');
        return;
    }
    
    pipelineList.innerHTML = ('<tr><td colspan="5" style="text-align: center; padding: 40px; color: var(--text-4);">' + t('common.loading') + '</td></tr>');
    
    try {
        if (typeof window.loadPipelineStepDefs === 'function') {
            await window.loadPipelineStepDefs(true);
        }
        const response = await fetch('/api/pipeline/list');
        if (response.ok) {
            const pipelines = await response.json();
            if (pipelines && pipelines.length > 0) {
                renderPipelineList(pipelines);
            } else {
                pipelineList.innerHTML = ('<tr><td colspan="5" style="text-align: center; padding: 40px; color: var(--text-4);">' + t('system.pipeline.empty') + '</td></tr>');
            }
        } else {
            const errorText = await handleApiError(response);
            pipelineList.innerHTML = ('<tr><td colspan="5" style="text-align: center; padding: 40px; color: #dc2626;">' + t('common.loadFailed') + ': ') + escapeHtml(errorText || t('common.unknownError')) + '</td></tr>';
        }
    } catch (error) {
        console.error('Load pipelines error:', error);
        pipelineList.innerHTML = ('<tr><td colspan="5" style="text-align: center; padding: 40px; color: #dc2626;">' + t('common.loadFailed') + ': ') + escapeHtml(error.message) + '</td></tr>';
    }
}
window.loadPipelines = loadPipelines;

function pipelineTypeLabel(type) {
    if (type === 'ci') return 'CI';
    if (type === 'cd') return 'CD';
    if (type === 'cicd') return 'CI/CD';
    return type || 'CI/CD';
}

function pipelineTypeBadgeHtml(type) {
    const typeKey = type || 'cicd';
    const colors = {
        ci: { bg: '#eff6ff', fg: '#1d4ed8', border: '#bfdbfe' },
        cd: { bg: '#f0fdf4', fg: '#15803d', border: '#bbf7d0' },
        cicd: { bg: '#f5f3ff', fg: '#6d28d9', border: '#ddd6fe' }
    };
    const c = colors[typeKey] || colors.cicd;
    return `<span style="display:inline-block;padding:2px 8px;border-radius:999px;font-size:12px;font-weight:600;background:${/* html-safe: 上面写死的色值 */ c.bg};color:${/* html-safe: 上面写死的色值 */ c.fg};border:1px solid ${/* html-safe: 上面写死的色值 */ c.border};">${pipelineTypeLabel(typeKey)}</span>`;
}

function resolvePipelinePhaseSteps(pipeline) {
    const defs = window.pipelineStepDefCache || [];
    const ciSteps = [];
    const cdSteps = [];
    const steps = (pipeline.steps || [])
        .filter(step => step.enabled !== false)
        .sort((a, b) => (a.order || 0) - (b.order || 0));

    steps.forEach(step => {
        let name = step.stepName;
        let phase = null;
        if (step.stepTemplateId) {
            const def = defs.find(d => d.id === step.stepTemplateId);
            if (def) {
                name = def.name;
                phase = def.phase;
            }
        }
        if (!phase) {
            phase = PIPELINE_CI_STEP_TYPE_KEYS.includes(step.stepType) ? 'ci' : 'cd';
        }
        if (!name && step.stepType) {
            const typeKey = PIPELINE_CI_STEP_TYPES[step.stepType] || PIPELINE_CD_STEP_TYPES[step.stepType];
            name = typeKey ? t(typeKey) : step.stepType;
        }
        const label = name || '-';
        if (phase === 'cd') {
            cdSteps.push(label);
        } else {
            ciSteps.push(label);
        }
    });

    return { ciSteps, cdSteps };
}

function formatPipelineStepsInline(stepNames, phase) {
    const tagClass = phase === 'cd' ? 'pipeline-step-tag-cd' : 'pipeline-step-tag';
    if (!stepNames.length) {
        return ('<span class="pipeline-flow-empty">' + t('system.pipeline.noStepsShort') + '</span>');
    }
    return stepNames.map(stepName =>
        `<span class="${tagClass}">${escapeHtml(stepName)}</span>`
    ).join('<span class="pipeline-step-arrow">→</span>');
}

/** 流水线模版示意图：pipelineType 为 ci / cd 时只画对应的段；cicd 或旧数据没有类型时两段都画 */
function formatPipelineFlowHtml(buildNodeName, deployNodeName, ciSteps, cdSteps, pipelineType) {
    const showCi = pipelineType !== 'cd';
    const showCd = pipelineType !== 'ci';
    const ciTrack = `
                <div class="pipeline-flow-track pipeline-flow-ci">
                    <div class="pipeline-flow-track-header">
                        <span class="pipeline-flow-badge pipeline-flow-badge-ci">CI</span>
                        <span class="pipeline-flow-node" title="${t('system.pipeline.flowBuildNode')}">${escapeHtml(buildNodeName || '-')}</span>
                    </div>
                    <div class="pipeline-flow-track-steps">${/* html-safe: 函数内已转义 */ formatPipelineStepsInline(ciSteps, 'ci')}</div>
                </div>`;
    const cdTrack = `
                <div class="pipeline-flow-track pipeline-flow-cd">
                    <div class="pipeline-flow-track-header">
                        <span class="pipeline-flow-badge pipeline-flow-badge-cd">CD</span>
                        <span class="pipeline-flow-node" title="${deployNodeName ? t('system.pipeline.flowDeployNode') : t('system.pipeline.flowByClusterHint')}">${escapeHtml(deployNodeName || t('system.pipeline.flowByCluster'))}</span>
                    </div>
                    <div class="pipeline-flow-track-steps">${/* html-safe: 函数内已转义 */ formatPipelineStepsInline(cdSteps, 'cd')}</div>
                </div>`;
    const divider = showCi && showCd
        ? `<span class="pipeline-flow-divider" title="${t('system.pipeline.flowDivider')}">▸</span>`
        : '';
    return `
        <div class="pipeline-flow">
            <div class="pipeline-flow-tracks">${/* html-safe: 上面拼好的固定结构，变量已转义 */ (showCi ? ciTrack : '') + divider + (showCd ? cdTrack : '')}
            </div>
        </div>
    `;
}

// 渲染Pipeline列表
function renderPipelineList(pipelines) {
    const pipelineList = document.getElementById('pipelineList');
    if (!pipelineList) return;
    
    if (pipelines.length === 0) {
        pipelineList.innerHTML = ('<tr><td colspan="5" style="text-align: center; padding: 40px; color: var(--text-4);">' + t('system.pipeline.empty') + '</td></tr>');
        return;
    }
    
    pipelineList.innerHTML = pipelines.map(pipeline => {
        const statusText = (pipeline.status === 1 || pipeline.status === null) 
            ? ('<span class="status-tag is-on">' + t('common.enabled') + '</span>') 
            : ('<span class="status-tag is-off">' + t('common.disabled') + '</span>');
        const { ciSteps, cdSteps } = resolvePipelinePhaseSteps(pipeline);
        
        return `
            <tr>
                <td>${escapeHtml(pipeline.name || '-')}</td>
                <td>${pipelineTypeBadgeHtml(pipeline.pipelineType)}</td>
                <td class="pipeline-flow-cell">${formatPipelineFlowHtml(pipeline.buildNodeName, pipeline.deployNodeName, ciSteps, cdSteps, pipeline.pipelineType)}</td>
                <td>${statusText}</td>
                <td>
                    ${renderRowActions(`<button class="btn-edit" onclick="window.editPipeline(${pipeline.id})">${t('common.modify')}</button>
                        <button class="btn-secondary" onclick="window.clonePipeline(${pipeline.id})" title="${t('system.pipeline.cloneHint')}">${t('system.pipeline.clone')}</button>`,
                        [{ label: t('common.delete'), fn: 'deletePipeline', args: [pipeline.id], tone: 'danger' }])}
                </td>
            </tr>
        `;
    }).join('');
    bindOverflowHints(pipelineList);
}
window.renderPipelineList = renderPipelineList;

// 显示添加Pipeline模态框
async function showAddPipelineModal() {
    if (typeof window.showModal !== 'function') {
        console.error('showModal function not available');
        notify(t('system.msg.modalNotLoaded'));
        return;
    }
    
    // 刷新节点列表
    if (typeof window.refreshGlobalNodes === 'function') {
    try {
            await window.refreshGlobalNodes();
    } catch (error) {
        console.error('Error refreshing nodes:', error);
        }
    }
    if (typeof window.loadPipelineStepDefs === 'function') {
        await window.loadPipelineStepDefs(true);
    }
    
    const content = `
        <form id="createPipelineForm" class="modal-form-scroll">
            <div class="form-item">
                <label>${t('system.pipeline.name')}${REQUIRED_MARK}</label>
                <input type="text" name="name" placeholder="${t('system.pipeline.namePlaceholder')}" required>
            </div>
            <div class="form-item">
                <label>${t('system.pipeline.type')}${REQUIRED_MARK}</label>
                <select name="pipelineType" required>
                    <option value="cicd" selected>${t('system.pipeline.typeCicd')}</option>
                    <option value="ci">${t('system.pipeline.typeCi')}</option>
                    <option value="cd">${t('system.pipeline.typeCd')}</option>
                </select>
                <small style="color:#6b7280;">${t('system.pipeline.typeHint')}</small>
            </div>
            <div class="form-item">
                <label>${t('common.status')}</label>
                <select name="status">
                    <option value="1" selected>${t('common.enabled')}</option>
                    <option value="0">${t('common.disabled')}</option>
                </select>
            </div>
            ${buildPipelineNodeSectionHtml()}
        </form>
    `;
    
    window.showModal(t('system.pipeline.createTitle'), content, async () => {
        const form = document.getElementById('createPipelineForm');
        if (!form) {
            notify(t('system.pipeline.msg.formMissing'));
            return;
        }
        // 默认步骤还在逐个加载：现在保存只会带上已加载出来的几步
        if (isFilling(form)) {
            notify(t('common.stillLoading'), 'warning');
            return;
        }
        
        const data = collectPipelineFormData(form);
        if (!data) return;
        if (typeof window.passTemplateVarChecks === 'function'
                && !await window.passTemplateVarChecks(form)) {
            return;
        }
        
        try {
            const response = await fetch('/api/pipeline/create', {
                method: 'POST',
                headers: { 'Content-Type': 'application/json' },
                body: JSON.stringify(data)
            });
            
            if (response.ok) {
                notify(t('common.createOk'));
                window.loadPipelines();
                window.closeModal();
            } else {
                const errorMessage = await (typeof window.handleApiError === 'function' ? window.handleApiError(response) : response.text());
                notify((t('common.createFailed') + ': ') + errorMessage);
            }
        } catch (error) {
            console.error('Create pipeline error:', error);
            notify((t('common.createFailed') + ': ') + (error.message || t('common.networkError')));
        }
    });
    
    mountPipelineFormExtensions(document.getElementById('createPipelineForm'));
    // 步骤在弹窗显示后才逐个异步加进来：加载期间表单带 data-filling，保存时拦下（见 utils.js withFilling）
    withFilling(document.getElementById('createPipelineForm'), async () => {
        await new Promise(resolve => setTimeout(resolve, 100));
        await initDefaultPipelineSteps();
    }).catch(error => console.error('Init pipeline steps error:', error));
}
window.showAddPipelineModal = showAddPipelineModal;

// 编辑Pipeline
async function editPipeline(id) {
    try {
        const response = await fetch(`/api/pipeline/${id}`);
        if (response.ok) {
            const pipeline = await response.json();
            showEditPipelineModal(pipeline);
        } else {
            notify(t('common.loadFailed'));
        }
    } catch (error) {
        notify((t('common.loadFailed') + ': ') + error.message);
    }
}
window.editPipeline = editPipeline;

/**
 * 克隆流水线模版：复制类型、步骤、节点等，名称可改。
 */
async function clonePipeline(id) {
    try {
        const response = await fetch(`/api/pipeline/${id}`);
        if (!response.ok) {
            notify(t('system.pipeline.msg.sourceLoadFailed'));
            return;
        }
        const source = await response.json();
        const defaultName = (source.name || t('system.pipeline.unnamed')) + t('system.pipeline.copySuffix');
        const newName = await promptDialog(t('system.pipeline.cloneNameLabel'), defaultName, { title: t('system.pipeline.cloneTitle'), required: true });
        if (newName === null) {
            return;
        }
        if (!String(newName).trim()) {
            notify(t('system.pipeline.msg.templateNameRequired'));
            return;
        }

        const cloneResp = await fetch(`/api/pipeline/${id}/clone`, {
            method: 'POST',
            headers: { 'Content-Type': 'application/json' },
            body: JSON.stringify({ name: String(newName).trim() })
        });
        if (cloneResp.ok) {
            notify(t('system.pipeline.msg.cloneOk'));
            if (typeof window.loadPipelines === 'function') {
                window.loadPipelines();
            }
        } else {
            const errorMessage = await (typeof window.handleApiError === 'function'
                ? window.handleApiError(cloneResp)
                : cloneResp.text());
            notify((t('system.pipeline.msg.cloneFailed') + ': ') + errorMessage);
        }
    } catch (error) {
        notify((t('system.pipeline.msg.cloneFailed') + ': ') + (error.message || t('common.networkError')));
    }
}
window.clonePipeline = clonePipeline;

// 显示编辑Pipeline模态框
async function showEditPipelineModal(pipeline) {
    if (typeof window.showModal !== 'function') {
        notify(t('system.msg.modalNotLoaded'));
        return;
    }
    
    // 刷新节点列表
    if (typeof window.refreshGlobalNodes === 'function') {
        await window.refreshGlobalNodes();
    }
    if (typeof window.loadPipelineStepDefs === 'function') {
        await window.loadPipelineStepDefs(true);
    }
    
    const currentType = pipeline.pipelineType || 'cicd';
    const content = `
        <form id="editPipelineForm" class="modal-form-scroll">
            <div class="form-item">
                <label>${t('system.pipeline.name')}${REQUIRED_MARK}</label>
                <input type="text" name="name" value="${escapeHtml(pipeline.name || '')}" required>
            </div>
            <div class="form-item">
                <label>${t('system.pipeline.type')}${REQUIRED_MARK}</label>
                <select name="pipelineType" required>
                    <option value="cicd" ${currentType === 'cicd' ? 'selected' : ''}>${t('system.pipeline.typeCicd')}</option>
                    <option value="ci" ${currentType === 'ci' ? 'selected' : ''}>${t('system.pipeline.typeCi')}</option>
                    <option value="cd" ${currentType === 'cd' ? 'selected' : ''}>${t('system.pipeline.typeCd')}</option>
                </select>
                <small style="color:#6b7280;">${t('system.pipeline.typeHint')}</small>
            </div>
            <div class="form-item">
                <label>${t('common.status')}</label>
                <select name="status">
                    <option value="1" ${pipeline.status !== 0 ? 'selected' : ''}>${t('common.enabled')}</option>
                    <option value="0" ${pipeline.status === 0 ? 'selected' : ''}>${t('common.disabled')}</option>
                </select>
            </div>
            ${buildPipelineNodeSectionHtml(pipeline)}
        </form>
    `;
    
    window.showModal(t('system.pipeline.editTitle'), content, async () => {
        const form = document.getElementById('editPipelineForm');
        if (!form) {
            notify(t('system.pipeline.msg.formMissing'));
            return;
        }
        // 原有步骤还在逐个加载：现在保存会把没加载出来的步骤丢掉
        if (isFilling(form)) {
            notify(t('common.stillLoading'), 'warning');
            return;
        }
        
        const data = collectPipelineFormData(form);
        if (!data) return;
        if (typeof window.passTemplateVarChecks === 'function'
                && !await window.passTemplateVarChecks(form)) {
            return;
        }
        
        try {
            const response = await fetch(`/api/pipeline/${pipeline.id}`, {
                method: 'PUT',
                headers: { 'Content-Type': 'application/json' },
                body: JSON.stringify(data)
            });
            
            if (response.ok) {
                notify(t('common.updatedOk'));
                window.loadPipelines();
                window.closeModal();
            } else {
                const errorMessage = await (typeof window.handleApiError === 'function' ? window.handleApiError(response) : response.text());
                notify((t('common.updatedFailed') + ': ') + errorMessage);
            }
        } catch (error) {
            notify((t('common.updatedFailed') + ': ') + error.message);
        }
    });
    
    mountPipelineFormExtensions(document.getElementById('editPipelineForm'), pipeline);
    // 步骤在弹窗显示后才逐个异步加进来：加载期间表单带 data-filling，保存时拦下（见 utils.js withFilling）
    withFilling(document.getElementById('editPipelineForm'), async () => {
        await new Promise(resolve => setTimeout(resolve, 100));
        if (pipeline.steps && pipeline.steps.length > 0) {
            await loadPipelineStepsFromConfig(pipeline.steps);
        } else {
            await initDefaultPipelineSteps();
        }
    }).catch(error => console.error('Load pipeline steps error:', error));
}
window.showEditPipelineModal = showEditPipelineModal;

// Pipeline步骤计数器
// pipelineStepCounter 已在 core.js 中声明，这里不需要重复声明

// 关联 Pipeline 步骤（引用步骤定义；可选差异覆盖）
async function addPipelineStepRef(phase, selectedTemplateId, preservedOverrides, missingName) {
    phase = phase || 'ci';
    const containerId = phase === 'cd' ? 'pipelineCdStepsContainer' : 'pipelineCiStepsContainer';
    const container = document.getElementById(containerId);
    if (!container) return;

    const stepId = 'step_' + (pipelineStepCounter++);
    const phaseLabel = phase === 'cd' ? 'CD' : 'CI';
    const optionsHtml = typeof window.renderStepDefSelectOptions === 'function'
        ? window.renderStepDefSelectOptions(phase, selectedTemplateId, missingName)
        : ('<option value="">' + t('stepdef.select') + '</option>');

    const stepHtml = `
        <div class="pipeline-step-item" data-step-id="${escapeHtml(stepId)}" data-step-phase="${escapeHtml(phase)}" style="border:1px solid #ccc;border-radius:4px;padding:12px;margin-bottom:12px;background:white;">
            <div style="display:flex;justify-content:space-between;align-items:center;margin-bottom:8px;">
                <strong>${t('system.pipeline.stepTitle', { phase: phaseLabel })}</strong>
                <div style="display:flex;gap:4px;align-items:center;">
                    <button type="button" class="btn-secondary" data-step-move="up" title="${t('system.pipeline.moveUp')}"
                        onclick="window.movePipelineStep(${escapeHtml(JSON.stringify(stepId))}, -1)" style="padding:2px 8px;font-size:12px;">↑</button>
                    <button type="button" class="btn-secondary" data-step-move="down" title="${t('system.pipeline.moveDown')}"
                        onclick="window.movePipelineStep(${escapeHtml(JSON.stringify(stepId))}, 1)" style="padding:2px 8px;font-size:12px;">↓</button>
                    <button type="button" class="btn-danger" onclick="window.removePipelineStep(${escapeHtml(JSON.stringify(stepId))})" style="padding:2px 8px;font-size:12px;">${t('common.delete')}</button>
                </div>
            </div>
            <div class="form-item" style="margin:0;">
                <label style="font-size:12px;display:block;margin-bottom:4px;">${t('system.pipeline.selectStepDef')}${REQUIRED_MARK}</label>
                <select name="stepTemplateId_${escapeHtml(stepId)}" required style="width:100%;"
                        onchange="window.onPipelineStepDefChange(${escapeHtml(JSON.stringify(stepId))})">
                    ${optionsHtml}
                </select>
            </div>
            <div class="pipeline-step-override-host"></div>
            <input type="hidden" name="stepOrder_${escapeHtml(stepId)}" value="1">
        </div>
    `;
    container.insertAdjacentHTML('beforeend', stepHtml);
    window.updateStepNumbers();
    if (typeof window.refreshPipelineStepOverridePanel === 'function') {
        await window.refreshPipelineStepOverridePanel(stepId, preservedOverrides || null);
    }
}
window.addPipelineStepRef = addPipelineStepRef;
window.addPipelineStep = addPipelineStepRef;

async function onPipelineStepDefChange(stepId) {
    window.updateStepNumbers();
    if (typeof window.refreshPipelineStepOverridePanel === 'function') {
        // 切换步骤定义时清空旧覆盖，避免串类型配置
        await window.refreshPipelineStepOverridePanel(stepId, null);
    }
}
window.onPipelineStepDefChange = onPipelineStepDefChange;

async function addPipelineCiStep() {
    await window.addPipelineStepRef('ci');
}
window.addPipelineCiStep = addPipelineCiStep;

async function addPipelineCdStep() {
    await window.addPipelineStepRef('cd');
}
window.addPipelineCdStep = addPipelineCdStep;

async function addPipelineStepWrapper() {
    await window.addPipelineCiStep();
}
window.addPipelineStepWrapper = addPipelineStepWrapper;

// 删除Pipeline步骤
function removePipelineStep(stepId) {
    const stepItem = document.querySelector(`[data-step-id="${stepId}"]`);
    if (stepItem) {
        stepItem.remove();
        window.updateStepNumbers();
    }
}
window.removePipelineStep = removePipelineStep;

function movePipelineStep(stepId, direction) {
    const stepItem = document.querySelector(`[data-step-id="${stepId}"]`);
    if (!stepItem || !stepItem.parentElement) return;

    const container = stepItem.parentElement;
    const siblings = Array.from(container.querySelectorAll('.pipeline-step-item'));
    const index = siblings.indexOf(stepItem);
    const targetIndex = index + direction;
    if (targetIndex < 0 || targetIndex >= siblings.length) return;

    const targetItem = siblings[targetIndex];
    if (direction < 0) {
        container.insertBefore(stepItem, targetItem);
    } else {
        container.insertBefore(targetItem, stepItem);
    }
    window.updateStepNumbers();
}
window.movePipelineStep = movePipelineStep;

// 更新步骤编号
function updateStepNumbers() {
    const ciContainer = document.getElementById('pipelineCiStepsContainer');
    const cdContainer = document.getElementById('pipelineCdStepsContainer');
    if (!ciContainer && !cdContainer) return;

    let globalOrder = 1;

    function updateContainer(container, phaseLabel) {
        if (!container) return;
        const items = Array.from(container.querySelectorAll('.pipeline-step-item'));
        items.forEach((step, index) => {
            const stepId = step.getAttribute('data-step-id');
            const orderInput = step.querySelector(`[name="stepOrder_${stepId}"]`);
            if (orderInput) {
                orderInput.value = globalOrder;
            }
            step.setAttribute('data-step-order', globalOrder);
            globalOrder += 1;

            const title = step.querySelector('strong');
            if (title) {
                title.textContent = t('system.pipeline.stepTitle', { phase: phaseLabel }) + ' ' + (index + 1);
            }

            const upBtn = step.querySelector('button[data-step-move="up"]');
            const downBtn = step.querySelector('button[data-step-move="down"]');
            if (upBtn) upBtn.disabled = index === 0;
            if (downBtn) downBtn.disabled = index === items.length - 1;
        });
    }

    updateContainer(ciContainer, 'CI');
    updateContainer(cdContainer, 'CD');
}
window.updateStepNumbers = updateStepNumbers;

// 收集Pipeline步骤（步骤定义引用 + 可选差异覆盖）
// 有步骤没选步骤定义、或引用的步骤定义已不存在时提示第几步并返回 null（已提示过，调用方直接中止）；
// 引用已停用的步骤定义照常收集（运行时不看步骤定义的状态）
function collectPipelineSteps() {
    const steps = [];
    let invalid = null;
    const ciContainer = document.getElementById('pipelineCiStepsContainer');
    const cdContainer = document.getElementById('pipelineCdStepsContainer');
    const containers = [ciContainer, cdContainer].filter(Boolean);

    containers.forEach((container) => {
        container.querySelectorAll('.pipeline-step-item').forEach((item) => {
            const stepId = item.getAttribute('data-step-id');
            const templateSelect = item.querySelector(`[name="stepTemplateId_${stepId}"]`);
            const orderInput = item.querySelector(`[name="stepOrder_${stepId}"]`);

            if (invalid) return;
            const order = parseInt(orderInput?.value, 10) || 1;
            const keptOption = templateSelect && templateSelect.options[templateSelect.selectedIndex];
            if (!templateSelect || !templateSelect.value) {
                invalid = t('system.pipeline.msg.stepDefRequired', { n: order });
                return;
            }
            if (keptOption && keptOption.dataset.keptState === 'missing') {
                invalid = t('system.pipeline.msg.stepDefMissing', { n: order });
                return;
            }
            const step = {
                stepTemplateId: parseInt(templateSelect.value, 10),
                order,
                enabled: true
            };
            if (typeof window.collectPipelineStepOverrides === 'function') {
                const ov = window.collectPipelineStepOverrides(item, stepId);
                if (ov.parameters && Object.keys(ov.parameters).length > 0) {
                    step.parameters = ov.parameters;
                }
                if (ov.timeoutSeconds != null) {
                    step.timeoutSeconds = ov.timeoutSeconds;
                }
            }
            steps.push(step);
        });
    });

    if (invalid) {
        notify(invalid, 'error');
        return null;
    }
    return steps.sort((a, b) => a.order - b.order);
}
window.collectPipelineSteps = collectPipelineSteps;

// 删除Pipeline
async function deletePipeline(id) {
    if (!await confirmDialog(t('system.pipeline.deleteConfirm'))) return;
    
    try {
        const response = await fetch(`/api/pipeline/${id}`, { method: 'DELETE' });
        if (response.ok) {
            notify(t('common.deleteOk'));
            window.loadPipelines();
        } else {
            notify(t('common.deleteFailed') + ': ' + await handleApiError(response), 'error');
        }
    } catch (error) {
        notify((t('common.deleteFailed') + ': ') + error.message, 'error');
    }
}
window.deletePipeline = deletePipeline;

// ============================================
// 系统配置功能
// ============================================

// 加载系统配置
async function loadSystemConfigs() {
    try {
        const response = await fetch('/api/system/config/list');
        if (response.ok) {
            const configs = await response.json();
            if (configs && configs.length > 0) {
                configs.forEach(config => {
                    const input = document.querySelector(`[name="${config.configType}.${config.configKey}"]`);
                    if (input) {
                        if (input.type === 'checkbox') {
                            input.checked = config.configValue === 'true';
                        } else {
                        input.value = config.configValue || '';
                        }
                    }
                });
            }
        }
    } catch (error) {
        console.error('Load system configs error:', error);
    }
}
window.loadSystemConfigs = loadSystemConfigs;
