// ============================================
// Pipeline 步骤定义模块（可复用步骤）
// ============================================

// 用函数而不是常量：标签随当前语言变化，每次取值时翻译
function stepTypeLabels() {
    return {
    checkout: t('stepdef.type.checkout'),
    test: t('stepdef.type.test'),
    code_scan: t('stepdef.type.codeScan'),
    build: t('stepdef.type.build'),
    docker_build: t('stepdef.type.dockerBuild'),
    push_image: t('stepdef.type.pushImage'),
    deploy: t('stepdef.type.deploy'),
    check_deploy: t('stepdef.type.checkDeploy'),
    render_template: t('stepdef.type.renderTemplate'),
    clean: t('stepdef.type.clean'),
    clean_workspace: t('stepdef.type.cleanWorkspace'),
    rollback: t('stepdef.type.rollback'),
    notify: t('stepdef.type.notify')
    };
}

// 只决定新建时预选的阶段：test 预选 CI，用户可改成 CD；code_scan 只能放 CI（见 STEP_TYPE_PHASES）
const CI_STEP_TYPES = ['checkout', 'test', 'code_scan', 'build', 'docker_build', 'push_image', 'clean', 'clean_workspace'];
const CD_STEP_TYPES = ['deploy', 'check_deploy', 'render_template', 'rollback', 'notify'];

function stepContentFields() {
    const fields = {
    checkout: [
        { key: 'branch', label: t('stepdef.field.branch'), type: 'text', placeholder: t('stepdef.field.branchPlaceholder') }
    ],
    test: [
        { key: 'codeSource', label: t('stepdef.field.codeSource'), type: 'select', defaultValue: 'workspace',
          options: [
              { value: 'workspace', label: t('stepdef.field.codeSourceWorkspace') },
              { value: 'git', label: t('stepdef.field.codeSourceGit') },
              { value: 'none', label: t('stepdef.field.codeSourceNone') }
          ],
          hint: t('stepdef.field.codeSourceHint') },
        { key: 'testRepo', label: t('stepdef.field.testRepo'), type: 'text', required: true, showWhen: { codeSource: ['git'] },
          placeholder: 'https://git.example.com/qa/api-tests.git', hint: t('stepdef.field.testRepoHint') },
        { key: 'testBranch', label: t('stepdef.field.testBranch'), type: 'text', defaultValue: 'main', showWhen: { codeSource: ['git'] },
          placeholder: 'main', hint: t('stepdef.field.testBranchHint') },
        { key: 'testCommand', label: t('stepdef.field.testCommand'), type: 'textarea', rows: 4, required: true,
          placeholder: 'mvn -B test',
          hint: t('stepdef.field.variables') + '${serviceName} ${namespace} ${branch} ${imageTag} ${image} ${commitId}' + t('stepdef.field.qualityVariablesNote') },
        { type: 'presets' },
        { key: 'reportPaths', label: t('stepdef.field.reportPaths'), type: 'textarea', rows: 2,
          placeholder: '**/target/surefire-reports/TEST-*.xml', hint: t('stepdef.field.reportPathsHint') },
        { key: 'failMode', label: t('stepdef.field.failMode'), type: 'select', defaultValue: 'fail',
          options: [
              { value: 'fail', label: t('stepdef.field.failModeFail') },
              { value: 'warn', label: t('stepdef.field.failModeWarn') }
          ],
          hint: t('stepdef.field.failModeHint') }
    ],
    code_scan: [
        { key: 'componentId', label: t('stepdef.field.sonarComponent'), type: 'component-select', componentType: 'sonarqube', required: true,
          hint: t('stepdef.field.sonarComponentHint') },
        { key: 'scanCommand', label: t('stepdef.field.scanCommand'), type: 'textarea', rows: 3, required: true,
          placeholder: 'sonar-scanner -Dsonar.host.url=${sonarHostUrl} -Dsonar.projectKey=${serviceName}',
          hint: t('stepdef.field.variables') + '${sonarHostUrl} ${serviceName} ${namespace} ${branch} ${commitId}' + t('stepdef.field.scanCommandNote') },
        { type: 'presets' },
        { key: 'waitQualityGate', label: t('stepdef.field.waitQualityGate'), type: 'checkbox', defaultValue: 'true',
          checkboxLabel: t('stepdef.field.waitQualityGateLabel'), hint: t('stepdef.field.waitQualityGateHint') }
    ],
    build: [
        { key: 'buildCommand', label: t('stepdef.field.buildCommand'), type: 'textarea', rows: 3, placeholder: 'mvn clean package -DskipTests', required: true },
        { key: 'collectArtifact', label: t('stepdef.field.collectArtifact'), type: 'text', placeholder: 'target/app.jar',
          hint: t('stepdef.field.collectArtifactHint') }
    ],
    docker_build: [
        { key: 'dockerfileTemplateId', label: t('stepdef.field.dockerfileTemplate'), type: 'template-select', templateType: 'dockerfile', contentKey: 'dockerfileContent', required: true },
        { key: 'dockerfilePath', label: t('stepdef.field.dockerfilePath'), type: 'text', placeholder: 'Dockerfile', defaultValue: 'Dockerfile' },
        { key: 'dockerfileContent', label: t('stepdef.field.dockerfileContent'), type: 'textarea', rows: 10, placeholder: t('stepdef.field.dockerfileContentPlaceholder') },
        { key: 'dockerBuildArgs', label: t('stepdef.field.dockerBuildArgs'), type: 'text', placeholder: t('stepdef.field.dockerBuildArgsPlaceholder') },
        { key: 'dockerBuildCommand', label: t('stepdef.field.dockerBuildCommand'), type: 'text', required: true,
          placeholder: 'docker build -f ${dockerfilePath} -t ${harbor}/${namespace}/${serviceName}:${tag} ${workspace}',
          defaultValue: 'docker build -f ${dockerfilePath} -t ${harbor}/${namespace}/${serviceName}:${tag} ${workspace}',
          hint: (t('stepdef.field.variables') + '${registry} ${namespace} ${serviceName} ${tag} ${dockerfilePath} ${workspace}' + t('stepdef.field.registryAliasNote')) }
    ],
    push_image: [
        { type: 'hint', text: (t('stepdef.field.pushHintBefore') + '${imageFullName}' + t('stepdef.field.pushHintAfter')) },
        { key: 'dockerPushCommand', label: t('stepdef.field.dockerPushCommand'), type: 'text', required: true,
          placeholder: 'docker push ${imageFullName}',
          defaultValue: 'docker push ${imageFullName}',
          hint: (t('stepdef.field.variables') + '${imageFullName} / ${image}' + t('stepdef.field.pushVariablesNote')) },
        { key: 'dockerPushArgs', label: t('stepdef.field.dockerPushArgs'), type: 'text', placeholder: t('stepdef.field.dockerPushArgsPlaceholder') }
    ],
    render_template: [
        { key: 'deploymentTemplateId', label: t('stepdef.field.deploymentTemplate'), type: 'template-select', templateType: 'deployment', contentKey: 'deploymentTemplateContent', required: true },
        { key: 'serviceTemplateId', label: t('stepdef.field.serviceTemplate'), type: 'template-select', templateType: 'service', contentKey: 'serviceTemplateContent' },
        { key: 'serviceType', type: 'hidden' },
        { key: 'outputDir', label: t('stepdef.field.outputDir'), type: 'text', placeholder: 'manifests', defaultValue: 'manifests' },
        { key: 'deploymentTemplateContent', label: t('stepdef.field.deploymentContent'), type: 'textarea', rows: 10, placeholder: t('stepdef.field.deploymentContentPlaceholder') },
        { key: 'serviceTemplateContent', label: t('stepdef.field.serviceContent'), type: 'textarea', rows: 6, placeholder: t('stepdef.field.serviceContentPlaceholder') }
    ],
    deploy: [
        { key: 'deployScript', label: t('stepdef.field.deployScript'), type: 'textarea', rows: 3, placeholder: 'kubectl apply -f ...' }
    ],
    check_deploy: [
        { key: 'timeoutSeconds', label: t('stepdef.field.timeoutSeconds'), type: 'text', placeholder: '300', defaultValue: '300' }
    ],
    clean: [
        { key: 'cleanCommand', label: t('stepdef.field.cleanCommand'), type: 'textarea', rows: 2, placeholder: 'mvn clean' }
    ],
    clean_workspace: [
        { key: 'workspaceBase', label: t('stepdef.field.workspaceBase'), type: 'text', placeholder: '~/opsflow', defaultValue: '~/opsflow' },
        { key: 'workspacePath', label: t('stepdef.field.workspacePath'), type: 'text', placeholder: '~/opsflow/demo/dev/develop' },
        { key: 'cleanDocker', label: t('stepdef.field.cleanDocker'), type: 'text', placeholder: 'true / false', defaultValue: 'false' }
    ],
    rollback: [
        { key: 'toRevision', label: t('stepdef.field.toRevision'), type: 'text', placeholder: t('stepdef.field.toRevisionPlaceholder') },
        { key: 'waitRollout', label: t('stepdef.field.waitRollout'), type: 'text', placeholder: 'true / false', defaultValue: 'true' },
        { key: 'timeoutSeconds', label: t('stepdef.field.waitTimeout'), type: 'text', placeholder: '300', defaultValue: '300' }
    ],
    notify: [
        { key: 'message', label: t('stepdef.field.notifyMessage'), type: 'textarea', rows: 3, required: true,
          placeholder: t('stepdef.field.notifyMessagePlaceholder'), defaultValue: t('stepdef.field.notifyMessageDefault'),
          hint: t('stepdef.field.notifyMessageHint') + '${service} ${env} ${branch} ${image} ${jobNumber} ${trigger} ${project} ${pipeline}' },
        // 有扩展字段（如外部通知通道）时不显示
        { type: 'hint', text: t('stepdef.field.notifyNoChannelHint'), hideWhenExtended: true }
    ]
    };
    Object.keys(stepContentFieldExtensions).forEach(stepType => {
        const extra = availableStepContentFieldExtensions(stepType);
        if (extra.length) {
            fields[stepType] = (fields[stepType] || []).concat(extra);
        }
    });
    return fields;
}

/**
 * 步骤内容字段的扩展点：其他模块（如扩展脚本）可给某种步骤类型追加字段，追加在核心字段之后。
 * 字段格式同 stepContentFields()；另支持 type: 'custom'：
 *   render(value, ctx) → HTML 字符串（可返回 Promise），HTML 由扩展自己负责转义，
 *       其中取值的控件不要求 name；ctx = { stepType, contentConfig }
 *   collect(holder) → 字符串（空串表示不保存该项），holder 是包住 render 结果的元素
 * 可选 available() → false 时该字段不出现（如对应功能未开通）。
 * 同一步骤类型下 key 重复时后注册的替换先注册的。
 */
const stepContentFieldExtensions = {};

function registerStepContentFieldExtension(stepType, field) {
    if (!stepType || !field || !field.key) return;
    const list = (stepContentFieldExtensions[stepType] || []).filter(f => f.key !== field.key);
    list.push(field);
    stepContentFieldExtensions[stepType] = list;
}
window.registerStepContentFieldExtension = registerStepContentFieldExtension;

function availableStepContentFieldExtensions(stepType) {
    return (stepContentFieldExtensions[stepType] || []).filter(f => {
        try {
            return typeof f.available !== 'function' || f.available();
        } catch (e) {
            return false;
        }
    });
}

function hasStepContentFieldExtension(stepType) {
    return availableStepContentFieldExtensions(stepType).length > 0;
}

/**
 * 「填入示例」：按步骤类型、阶段给出一组写法，点了用 values 覆盖对应的内容字段（值为空串时清空该字段）。
 * 某个阶段没有单独的一组时用 ci 那组；noteKey 是点了以后显示在按钮下面的说明。
 */
const STEP_PRESETS = {
    test: {
        ci: [
            { id: 'maven', name: 'Maven', values: { testCommand: 'mvn -B test', reportPaths: '**/target/surefire-reports/TEST-*.xml' } },
            { id: 'gradle', name: 'Gradle', values: { testCommand: './gradlew test', reportPaths: '**/build/test-results/test/*.xml' } },
            { id: 'npm', name: 'npm', values: { testCommand: 'npm test', reportPaths: '' } },
            { id: 'go', name: 'Go', values: { testCommand: 'go test ./...', reportPaths: '' } }
        ],
        cd: [
            { id: 'pytest', name: 'pytest', values: { testCommand: 'pytest --junitxml=reports/junit.xml --target-env=${namespace}', reportPaths: 'reports/junit.xml' } },
            { id: 'newman', name: 'newman', values: { testCommand: 'newman run collection.json -e envs/${namespace}.json -r cli,junit --reporter-junit-export reports/junit.xml', reportPaths: 'reports/junit.xml' } },
            { id: 'jmeter', name: 'JMeter', values: { testCommand: 'jmeter -n -t smoke.jmx -Jenv=${namespace} -l reports/result.jtl', reportPaths: '' },
              noteKey: 'stepdef.preset.jmeterNote' }
        ]
    },
    code_scan: {
        ci: [
            // 用完整插件坐标：sonar:sonar 短前缀要求 settings.xml 配了 org.sonarsource.scanner.maven 插件组，没配会报 No plugin found for prefix 'sonar'
            { id: 'maven', name: 'Maven', values: { scanCommand: 'mvn -B -DskipTests verify org.sonarsource.scanner.maven:sonar-maven-plugin:3.11.0.3922:sonar -Dsonar.host.url=${sonarHostUrl} -Dsonar.projectKey=${serviceName}' },
              noteKey: 'stepdef.preset.sonarMavenJdkNote' },
            { id: 'gradle', name: 'Gradle', values: { scanCommand: './gradlew sonar -x test -Dsonar.host.url=${sonarHostUrl} -Dsonar.projectKey=${serviceName}' } },
            { id: 'sonar-scanner', name: 'sonar-scanner', values: { scanCommand: 'sonar-scanner -Dsonar.host.url=${sonarHostUrl} -Dsonar.projectKey=${serviceName} -Dsonar.sources=.' } }
        ]
    }
};

/** 下拉类字段：必填却没选时提示「请选择」，其余字段提示「请填写」 */
const STEP_SELECT_FIELD_TYPES = ['component-select', 'select', 'template-select'];

/** 只能放在某些阶段的步骤类型；后端保存时也会拒绝 */
const STEP_TYPE_PHASES = {
    code_scan: { phases: ['ci'], messageKey: 'stepdef.msg.codeScanCiOnly' }
};

/** 新建或换类型时，超时为空就预填的建议值（秒） */
const STEP_DEFAULT_TIMEOUTS = {
    code_scan: 900
};

function stepPresetsFor(stepType, phase) {
    const group = STEP_PRESETS[stepType];
    if (!group) return [];
    return group[phase] || group.ci || [];
}

function renderStepPresetsInner(stepType, phase) {
    const presets = stepPresetsFor(stepType, phase);
    if (!presets.length) return '';
    const buttons = presets.map(p => `<button type="button" class="btn-secondary btn-sm" data-preset="${escapeHtml(p.id)}"
            onclick="applyStepPreset(this)">${escapeHtml(p.name)}</button>`).join('');
    return `<span class="step-presets-label">${t('stepdef.preset.label')}</span>${/* html-safe: 已转义 */ buttons}`
        + '<small class="step-presets-note" data-step-preset-note hidden></small>';
}

function stepFormPhase(form) {
    const phaseSelect = form && form.querySelector('[name="phase"]');
    return phaseSelect ? phaseSelect.value : 'ci';
}

function applyStepPreset(btn) {
    const form = btn.closest('form');
    const holder = btn.closest('[data-step-presets]');
    if (!form || !holder) return;
    const preset = stepPresetsFor(holder.getAttribute('data-step-type'), stepFormPhase(form))
        .find(p => p.id === btn.getAttribute('data-preset'));
    if (!preset) return;
    Object.keys(preset.values).forEach(key => {
        const input = form.querySelector(`[name="content_${key}"]`);
        if (!input) return;
        input.value = preset.values[key];
        input.dispatchEvent(new Event('input', { bubbles: true }));
    });
    const note = holder.querySelector('[data-step-preset-note]');
    if (note) {
        note.textContent = preset.noteKey ? t(preset.noteKey) : '';
        note.hidden = !preset.noteKey;
    }
}
window.applyStepPreset = applyStepPreset;

/** 内容字段的显示条件（field.showWhen = { 控制字段 key: [取值…] }），取表单里控制字段的当前值 */
function stepFieldVisible(field, readValue) {
    if (!field.showWhen) return true;
    return Object.keys(field.showWhen).every(key => field.showWhen[key].includes(readValue(key)));
}

function updateStepContentVisibility(form) {
    if (!form) return;
    const stepType = form.querySelector('[name="stepType"]')?.value;
    const fields = stepContentFields()[stepType] || [];
    const read = key => form.querySelector(`[name="content_${key}"]`)?.value || '';
    fields.forEach(field => {
        if (!field.showWhen) return;
        const holder = form.querySelector(`[data-field-key="${CSS.escape(field.key)}"]`);
        if (!holder) return;
        const visible = stepFieldVisible(field, read);
        holder.hidden = !visible;
        holder.style.display = visible ? '' : 'none';
    });
}
window.updateStepContentVisibility = updateStepContentVisibility;

/** 阶段下拉变化：示例按钮换成该阶段的一组；只能放某些阶段的类型给出提示 */
function onStepDefPhaseChange(selectEl) {
    const form = selectEl.closest('form');
    if (!form) return;
    const stepType = form.querySelector('[name="stepType"]')?.value;
    form.querySelectorAll('[data-step-presets]').forEach(holder => {
        holder.innerHTML = renderStepPresetsInner(holder.getAttribute('data-step-type') || stepType, selectEl.value);
    });
    updateStepDefPhaseWarning(form);
}
window.onStepDefPhaseChange = onStepDefPhaseChange;

function stepPhaseViolation(stepType, phase) {
    const rule = STEP_TYPE_PHASES[stepType];
    return rule && phase && !rule.phases.includes(phase) ? t(rule.messageKey) : '';
}

function updateStepDefPhaseWarning(form) {
    const warning = form && form.querySelector('[data-phase-warning]');
    if (!warning) return;
    const text = stepPhaseViolation(form.querySelector('[name="stepType"]')?.value, stepFormPhase(form));
    warning.textContent = text;
    warning.hidden = !text;
}

/**
 * 按 STEP_TYPE_PHASES 限制阶段下拉：只能放某些阶段的类型，其余阶段选项设为不可选，当前值不允许时改成第一个允许的阶段；
 * 没有限制的类型恢复全部可选。改了阶段时同步刷新示例按钮和提示。
 */
function applyStepTypePhaseRule(form) {
    const phaseSelect = form && form.querySelector('[name="phase"]');
    if (!phaseSelect) return;
    const rule = STEP_TYPE_PHASES[form.querySelector('[name="stepType"]')?.value];
    Array.from(phaseSelect.options).forEach(opt => {
        opt.disabled = !!rule && !rule.phases.includes(opt.value);
    });
    if (rule && !rule.phases.includes(phaseSelect.value)) {
        phaseSelect.value = rule.phases[0];
        onStepDefPhaseChange(phaseSelect);
    }
}

function renderStepPhaseWarning() {
    return '<small class="step-phase-warning" data-phase-warning hidden></small>';
}

/** 换类型时预填建议超时：只在超时为空时填；之前自动填的值没被改过就清掉 */
function applyStepDefaultTimeout(form, stepType) {
    const input = form && form.querySelector('[name="timeoutSeconds"]');
    if (!input) return;
    if (input.dataset.autoTimeout && input.value === input.dataset.autoTimeout) {
        input.value = '';
    }
    delete input.dataset.autoTimeout;
    const suggested = STEP_DEFAULT_TIMEOUTS[stepType];
    if (suggested && !input.value) {
        input.value = String(suggested);
        input.dataset.autoTimeout = String(suggested);
    }
}

/** 组件下拉（field.type = 'component-select'）：只列启用的、类型为 field.componentType 的组件 */
async function loadStepComponentOptions(type) {
    try {
        const response = await fetch(`/api/component/options?type=${encodeURIComponent(type)}`);
        if (response.ok) {
            return (await response.json() || []).filter(c => !type || c.type === type);
        }
    } catch (e) {
        console.error('Load components for step error:', e);
    }
    return [];
}

function renderStepComponentOptions(components, selectedId) {
    const enabled = components.filter(c => c.status === 1 || c.status == null);
    let html = `<option value="">${t('stepdef.component.select')}</option>`;
    if (!enabled.length) {
        html += `<option value="" disabled>${t('stepdef.component.none')}</option>`;
    }
    const current = selectedId == null ? '' : String(selectedId);
    enabled.forEach(c => {
        const selected = current === String(c.id) ? ' selected' : '';
        html += `<option value="${escapeHtml(c.id)}"${selected}>${escapeHtml(c.name)}</option>`;
    });
    if (current && !enabled.some(c => String(c.id) === current)) {
        const c = components.find(item => String(item.id) === current);
        html += c
            ? keptOptionHtml(current, t('common.optionDisabled', { name: c.name }), 'disabled')
            : keptOptionHtml(current, t('common.optionMissing', { name: '#' + current }), 'missing');
    }
    return html;
}

let pipelineStepDefCache = [];
const stepTemplateCache = {};
// 列表接口返回的全部模板（含已停用），按 id 查名称和状态：当前值已停用时下拉框保留原值并标注
const stepTemplateIndex = {};

// 模版新建、编辑、启停、删除后由模版页调用，下次取步骤用的模版下拉时重新请求
function invalidateStepTemplateCache(type) {
    if (type) {
        delete stepTemplateCache[type];
    } else {
        Object.keys(stepTemplateCache).forEach(key => { delete stepTemplateCache[key]; });
    }
}
window.invalidateStepTemplateCache = invalidateStepTemplateCache;

async function loadStepTemplates(type, force) {
    if (!force && stepTemplateCache[type]) {
        return stepTemplateCache[type];
    }
    try {
        const response = await fetch(`/api/pipeline-template/list?type=${encodeURIComponent(type)}`);
        if (response.ok) {
            const all = await response.json() || [];
            all.forEach(tpl => { stepTemplateIndex[String(tpl.id)] = tpl; });
            const list = all.filter(tpl => tpl.status === 1 || tpl.status == null);
            stepTemplateCache[type] = list;
            return list;
        }
    } catch (e) {
        console.error('Load templates for step error:', e);
    }
    stepTemplateCache[type] = stepTemplateCache[type] || [];
    return stepTemplateCache[type];
}

function renderTemplateSelectOptions(templates, selectedId, emptyLabel) {
    let html = `<option value="">${escapeHtml(emptyLabel || t('stepdef.template.select'))}</option>`;
    if (!templates.length) {
        html += ('<option value="" disabled>' + t('stepdef.template.none') + '</option>');
    }
    templates.forEach(tpl => {
        const selected = selectedId != null && String(selectedId) === String(tpl.id) ? ' selected' : '';
        html += `<option value="${tpl.id}"${selected}>${escapeHtml(tpl.name)}</option>`;
    });
    // 当前关联的模板已停用或已不存在：保留原值并标注，保存时不会被清空
    const current = selectedId == null ? '' : String(selectedId);
    if (current && !templates.some(tpl => String(tpl.id) === current)) {
        const tpl = stepTemplateIndex[current];
        html += tpl
            ? keptOptionHtml(current, t('common.optionDisabled', { name: tpl.name }), 'disabled')
            : keptOptionHtml(current, t('common.optionMissing', { name: '#' + current }), 'missing');
    }
    return html;
}

// Service 类型取自所选 Service 模版（步骤里不能单独设置）：下拉下面的只读说明，没选模版时隐藏
function serviceTypeNoteText(serviceType) {
    return t('stepdef.field.serviceTypeNote', { type: serviceType || 'ClusterIP' });
}

function renderServiceTypeNote(templates, selectedId) {
    const current = selectedId == null ? '' : String(selectedId);
    const tpl = current ? ((templates || []).find(item => String(item.id) === current) || stepTemplateIndex[current]) : null;
    const shown = !!current;
    return `<small data-service-type-note style="display:${shown ? 'block' : 'none'};margin-top:4px;color:var(--text-2);">`
        + `${escapeHtml(shown ? serviceTypeNoteText(tpl && tpl.serviceType) : '')}</small>`;
}

function updateServiceTypeNote(selectEl, serviceType) {
    const note = selectEl.parentElement && selectEl.parentElement.querySelector('[data-service-type-note]');
    if (!note) return;
    if (serviceType == null) {
        note.style.display = 'none';
        note.textContent = '';
        return;
    }
    note.textContent = serviceTypeNoteText(serviceType);
    note.style.display = 'block';
}

function inferPhase(stepType) {
    return CI_STEP_TYPES.includes(stepType) ? 'ci' : 'cd';
}

function getStepTypeLabel(stepType) {
    return stepTypeLabels()[stepType] || stepType;
}

async function loadPipelineStepDefs(force) {
    if (!force && pipelineStepDefCache.length > 0) {
        return pipelineStepDefCache;
    }
    try {
        const response = await fetch('/api/pipeline-step-def/list');
        if (response.ok) {
            pipelineStepDefCache = await response.json() || [];
            window.pipelineStepDefCache = pipelineStepDefCache;
            return pipelineStepDefCache;
        }
    } catch (error) {
        console.error('Load pipeline step defs error:', error);
    }
    return pipelineStepDefCache;
}
window.loadPipelineStepDefs = loadPipelineStepDefs;

async function loadStepDefs() {
    const list = document.getElementById('stepDefList');
    if (!list) return;
    list.innerHTML = ('<tr><td colspan="7" style="text-align:center;padding:40px;color:var(--text-4);">' + t('common.loading') + '</td></tr>');
    const defs = await loadPipelineStepDefs(true);
    renderStepDefList(defs);
}
window.loadStepDefs = loadStepDefs;

function renderStepDefList(defs) {
    const list = document.getElementById('stepDefList');
    if (!list) return;
    if (!defs.length) {
        list.innerHTML = ('<tr><td colspan="7" style="text-align:center;padding:40px;color:var(--text-4);">' + t('stepdef.empty') + '</td></tr>');
        return;
    }
    list.innerHTML = defs.map(def => {
        const phaseText = def.phase === 'cd' ? 'CD' : 'CI';
        const statusText = (def.status === 1 || def.status == null)
            ? ('<span class="status-tag is-on">' + t('common.enabled') + '</span>')
            : ('<span class="status-tag is-off">' + t('common.disabled') + '</span>');
        const timeoutText = def.timeoutSeconds != null ? def.timeoutSeconds : '-';
        return `
            <tr>
                <td>${escapeHtml(def.name)}</td>
                <td>${escapeHtml(getStepTypeLabel(def.stepType))}</td>
                <td>${phaseText}</td>
                <td>${timeoutText}</td>
                <td>${escapeHtml(def.description || '-')}</td>
                <td>${statusText}</td>
                <td>
                    ${renderRowActions(`<button class="btn-edit" onclick="editStepDef(${def.id})">${t('common.modify')}</button>`,
                        [{ label: t('common.delete'), fn: 'deleteStepDef', args: [def.id], tone: 'danger' }])}
                </td>
            </tr>
        `;
    }).join('');
}

/**
 * 步骤内容框 → 检查类型；挂上模版管理同一套变量检查。
 * 命令字段的类型对应后端 StepCommandVariables（各命令执行时实际替换的变量不同）。
 */
const STEP_CONTENT_TEMPLATE_TYPE = {
    dockerfileContent: 'dockerfile',
    deploymentTemplateContent: 'deployment',
    serviceTemplateContent: 'service',
    buildCommand: 'build-command',
    dockerBuildCommand: 'docker-build-command',
    dockerPushCommand: 'docker-push-command',
    deployScript: 'deploy-script',
    cleanCommand: 'clean-command'
};

function appendTemplateVarCheckHtml(textareaName, contentKey) {
    const type = STEP_CONTENT_TEMPLATE_TYPE[contentKey];
    if (!type || typeof window.buildTemplateVarCheckHtml !== 'function') {
        return '';
    }
    return window.buildTemplateVarCheckHtml({ type, textareaName });
}

function wireStepTemplateVarChecks(root) {
    if (root && typeof window.wireTemplateVarChecks === 'function') {
        window.wireTemplateVarChecks(root);
    }
}

async function passStepTemplateVarChecks(root) {
    if (!root || typeof window.passTemplateVarChecks !== 'function') {
        return true;
    }
    return window.passTemplateVarChecks(root);
}

/**
 * 渲染某种步骤的内容字段。phase 用于「填入示例」选哪一组（不传按 CI）。
 * 每个字段外层带 data-field-key；有 showWhen 的字段按控制字段的取值显示或隐藏（updateStepContentVisibility）。
 */
async function buildStepContentFieldsHtml(stepType, contentConfig, phase) {
    contentConfig = contentConfig || {};
    const fields = stepContentFields()[stepType] || [];
    if (!fields.length) {
        return ('<div style="color:var(--text-3);font-size:13px;padding:8px 0;">' + t('stepdef.content.none') + '</div>');
    }
    const valueOf = field => (contentConfig[field.key] != null ? String(contentConfig[field.key]) : (field.defaultValue || ''));
    const readInitial = key => {
        const ctrl = fields.find(f => f.key === key);
        return ctrl ? valueOf(ctrl) : (contentConfig[key] || '');
    };
    const parts = [];
    for (const field of fields) {
        const value = valueOf(field);
        const required = field.required && !field.showWhen ? ' required' : '';
        const fieldMark = field.required ? REQUIRED_MARK : '';
        const hintHtml = field.hint ? `<small style="color:var(--text-3);">${escapeHtml(field.hint)}</small>` : '';
        const visible = stepFieldVisible(field, readInitial);
        const keyAttr = field.key
            ? ` data-field-key="${escapeHtml(field.key)}"${visible ? '' : ' hidden style="display:none"'}`
            : '';
        if (field.type === 'hint') {
            if (field.hideWhenExtended && hasStepContentFieldExtension(stepType)) {
                continue;
            }
            parts.push(`
                <div style="margin:8px 0 12px;padding:10px 12px;background:#f8fafc;border:1px solid #e5e7eb;border-radius:6px;font-size:13px;color:#4b5563;line-height:1.5;">
                    ${escapeHtml(field.text || '')}
                </div>
            `);
            continue;
        }
        if (field.type === 'presets') {
            parts.push(`<div class="step-presets" data-step-presets data-step-type="${escapeHtml(stepType)}">`
                + renderStepPresetsInner(stepType, phase || 'ci') + '</div>');
            continue;
        }
        if (field.type === 'template-select') {
            const templates = await loadStepTemplates(field.templateType);
            const emptyLabel = field.required ? t('stepdef.template.select') : t('stepdef.template.noLink');
            parts.push(`
                <div class="form-item"${keyAttr}>
                    <label>${escapeHtml(field.label)}${fieldMark}</label>
                    <select name="content_${escapeHtml(field.key)}" data-content-key="${escapeHtml(field.contentKey || '')}"
                            data-template-type="${escapeHtml(field.templateType || '')}"
                            onchange="onStepTemplateSelectChange(this)"${required}>
                        ${renderTemplateSelectOptions(templates, value, emptyLabel)}
                    </select>
                    <small style="color:var(--text-3);">${t('stepdef.template.hint')}</small>
                    ${field.templateType === 'service' ? renderServiceTypeNote(templates, value) : ''}
                </div>
            `);
            continue;
        }
        if (field.type === 'component-select') {
            const components = await loadStepComponentOptions(field.componentType);
            parts.push(`
                <div class="form-item"${keyAttr}>
                    <label>${escapeHtml(field.label)}${fieldMark}</label>
                    <select name="content_${escapeHtml(field.key)}"${required}>
                        ${renderStepComponentOptions(components, value)}
                    </select>
                    ${hintHtml}
                </div>
            `);
            continue;
        }
        if (field.type === 'select') {
            const options = (field.options || []).map(opt =>
                `<option value="${escapeHtml(opt.value)}"${String(opt.value) === value ? ' selected' : ''}>${escapeHtml(opt.label)}</option>`).join('');
            parts.push(`
                <div class="form-item"${keyAttr}>
                    <label>${escapeHtml(field.label)}${fieldMark}</label>
                    <select name="content_${escapeHtml(field.key)}" onchange="updateStepContentVisibility(this.form)"${required}>
                        ${/* html-safe: 已转义 */ options}
                    </select>
                    ${hintHtml}
                </div>
            `);
            continue;
        }
        if (field.type === 'checkbox') {
            parts.push(`
                <div class="form-item"${keyAttr}>
                    <label>${escapeHtml(field.label)}</label>
                    <label class="step-content-check">
                        <input type="checkbox" name="content_${escapeHtml(field.key)}" value="true"${value === 'true' ? ' checked' : ''}>
                        <span>${escapeHtml(field.checkboxLabel || field.label)}</span>
                    </label>
                    ${hintHtml}
                </div>
            `);
            continue;
        }
        if (field.type === 'custom') {
            if (typeof field.render === 'function') {
                try {
                    parts.push(`<div class="form-item step-content-custom" data-content-custom="${escapeHtml(field.key)}">`
                        + (await field.render(contentConfig[field.key] != null ? String(contentConfig[field.key]) : '',
                            { stepType, contentConfig }) || '')
                        + '</div>');
                } catch (e) {
                    console.error('Render step content extension error:', field.key, e);
                }
            }
            continue;
        }
        if (field.type === 'hidden') {
            parts.push(`<input type="hidden" name="content_${escapeHtml(field.key)}" value="${escapeHtml(value)}">`);
            continue;
        }
        if (field.type === 'textarea') {
            const textareaName = `content_${field.key}`;
            parts.push(`
                <div class="form-item"${keyAttr}>
                    <label>${escapeHtml(field.label)}${fieldMark}</label>
                    <textarea name="${textareaName}" rows="${escapeHtml(field.rows || 3)}" placeholder="${escapeHtml(field.placeholder || '')}"${required}>${escapeHtml(value)}</textarea>
                    ${hintHtml}
                    ${appendTemplateVarCheckHtml(textareaName, field.key)}
                </div>
            `);
            continue;
        }
        parts.push(`
            <div class="form-item"${keyAttr}>
                <label>${escapeHtml(field.label)}${fieldMark}</label>
                <input type="text" name="content_${escapeHtml(field.key)}" value="${escapeHtml(value)}"
                       placeholder="${escapeHtml(field.placeholder || '')}"
                       style="width:100%;box-sizing:border-box;font-family:ui-monospace,SFMono-Regular,Menlo,Monaco,Consolas,monospace;font-size:13px;"${required}>
                ${hintHtml}
                ${appendTemplateVarCheckHtml(`content_${field.key}`, field.key)}
            </div>
        `);
    }
    return parts.join('');
}

async function onStepTemplateSelectChange(selectEl) {
    const contentKey = selectEl.getAttribute('data-content-key');
    if (!contentKey) return;
    const form = selectEl.closest('form');
    if (!form) return;
    const contentInput = form.querySelector(`[name="content_${contentKey}"]`);
    if (!contentInput) return;
    const templateType = selectEl.getAttribute('data-template-type') || '';
    const templateId = selectEl.value;
    if (!templateId) {
        contentInput.value = '';
        if (templateType === 'service') {
            setHiddenStepField(form, 'serviceType', '');
            updateServiceTypeNote(selectEl, null);
        }
        return;
    }
    try {
        const response = await fetch(`/api/pipeline-template/${templateId}`);
        if (!response.ok) {
            notify(t('stepdef.msg.templateLoadFailed'));
            return;
        }
        const template = await response.json();
        contentInput.value = template.content || '';
        contentInput.dispatchEvent(new Event('input', { bubbles: true }));
        if (templateType === 'service' || template.type === 'service') {
            setHiddenStepField(form, 'serviceType', template.serviceType || 'ClusterIP');
            updateServiceTypeNote(selectEl, template.serviceType || 'ClusterIP');
        }
    } catch (e) {
        notify((t('stepdef.msg.templateLoadFailed') + ': ') + e.message);
    }
}

function setHiddenStepField(form, key, value) {
    let input = form.querySelector(`[name="content_${key}"]`);
    if (!input) {
        input = document.createElement('input');
        input.type = 'hidden';
        input.name = `content_${key}`;
        form.appendChild(input);
    }
    input.value = value == null ? '' : String(value);
}
window.onStepTemplateSelectChange = onStepTemplateSelectChange;

async function refreshContentConfigFromTemplates(contentConfig) {
    contentConfig = contentConfig || {};
    const bindings = [
        { idKey: 'dockerfileTemplateId', contentKey: 'dockerfileContent' },
        { idKey: 'deploymentTemplateId', contentKey: 'deploymentTemplateContent' },
        { idKey: 'serviceTemplateId', contentKey: 'serviceTemplateContent', serviceTypeKey: 'serviceType' }
    ];
    for (const binding of bindings) {
        const id = contentConfig[binding.idKey];
        if (!id) continue;
        try {
            const response = await fetch(`/api/pipeline-template/${id}`);
            if (!response.ok) continue;
            const template = await response.json();
            if (template.content != null) {
                contentConfig[binding.contentKey] = template.content;
            }
            if (binding.serviceTypeKey && template.serviceType) {
                contentConfig[binding.serviceTypeKey] = template.serviceType;
            }
        } catch (e) {
            console.warn('Refresh linked template failed:', binding.idKey, e);
        }
    }
    return contentConfig;
}

async function onStepDefTypeChange(selectEl) {
    const form = selectEl.closest('form');
    if (!form) return;
    const container = form.querySelector('#stepDefContentFields');
    if (!container) return;
    const stepType = selectEl.value;
    const phaseSelect = form.querySelector('[name="phase"]');
    if (phaseSelect && stepType) {
        phaseSelect.value = inferPhase(stepType);
    }
    applyStepTypePhaseRule(form);
    applyStepDefaultTimeout(form, stepType);
    updateStepDefPhaseWarning(form);
    container.innerHTML = ('<div style="color:var(--text-3);font-size:13px;">' + t('stepdef.content.loading') + '</div>');
    container.innerHTML = await buildStepContentFieldsHtml(stepType, {}, stepFormPhase(form));
    wireStepTemplateVarChecks(form);
}

function collectStepDefFormData(form) {
    const name = (form.querySelector('[name="name"]')?.value || '').trim();
    const stepType = form.querySelector('[name="stepType"]')?.value;
    const phase = form.querySelector('[name="phase"]')?.value;
    const description = (form.querySelector('[name="description"]')?.value || '').trim();
    const timeoutRaw = (form.querySelector('[name="timeoutSeconds"]')?.value || '').trim();
    // 留空提交 null：后端按配置的默认超时保存（opsflow.pipeline.step-default-timeout-seconds）
    const timeoutSeconds = timeoutRaw ? parseInt(timeoutRaw, 10) : null;
    if (!name) { notify(t('stepdef.msg.nameRequired')); return null; }
    if (!stepType) { notify(t('stepdef.msg.typeRequired')); return null; }
    if (!phase) { notify(t('stepdef.msg.phaseRequired')); return null; }
    const phaseViolation = stepPhaseViolation(stepType, phase);
    if (phaseViolation) { notify(phaseViolation); return null; }
    if (timeoutSeconds !== null && (!Number.isFinite(timeoutSeconds) || timeoutSeconds < 1)) {
        notify(t('stepdef.msg.timeoutInvalid'));
        return null;
    }

    const contentConfig = {};
    const fields = stepContentFields()[stepType] || [];
    const readContent = key => form.querySelector(`[name="content_${key}"]`)?.value || '';
    for (const field of fields) {
        // 按条件隐藏的字段（如测试代码来源不是测试仓库时的仓库地址）不校验、不保存
        if (!field.key || !stepFieldVisible(field, readContent)) continue;
        let val;
        if (field.type === 'custom') {
            const holder = form.querySelector(`[data-content-custom="${CSS.escape(field.key)}"]`);
            if (!holder || typeof field.collect !== 'function') continue;
            val = String(field.collect(holder) || '').trim();
        } else {
            const input = form.querySelector(`[name="content_${field.key}"]`);
            if (!input) continue;
            val = field.type === 'checkbox' ? (input.checked ? 'true' : 'false') : (input.value || '').trim();
        }
        if (field.required && !val) {
            notify(t(STEP_SELECT_FIELD_TYPES.includes(field.type) ? 'stepdef.msg.fieldSelectRequired' : 'stepdef.msg.fieldRequired',
                { field: field.label }));
            return null;
        }
        if (val) contentConfig[field.key] = val;
    }
    if (stepType === 'docker_build' && !contentConfig.dockerfileContent) {
        notify(t('stepdef.msg.dockerfileRequired'));
        return null;
    }
    if (stepType === 'render_template' && !contentConfig.deploymentTemplateContent) {
        notify(t('stepdef.msg.deploymentRequired'));
        return null;
    }
    const statusRaw = form.querySelector('[name="status"]')?.value;
    const status = statusRaw === '0' ? 0 : 1;
    return { name, stepType, phase, description, timeoutSeconds, contentConfig, status };
}

function showCreateStepDefModal() {
    if (typeof window.showModal !== 'function') {
        notify(t('stepdef.msg.modalNotLoaded'));
        return;
    }
    const stepTypeOptions = Object.entries(stepTypeLabels()).map(([k, v]) => `<option value="${escapeHtml(k)}">${escapeHtml(v)}</option>`).join('');
    const content = `
        <form id="createStepDefForm" class="tpl-form">
            <div class="form-item"><label>${t('stepdef.form.name')}${REQUIRED_MARK}</label><input type="text" name="name" placeholder="${t('stepdef.form.namePlaceholder')}" required></div>
            <div class="form-item">
                <label>${t('stepdef.form.type')}${REQUIRED_MARK}</label>
                <select name="stepType" required onchange="onStepDefTypeChange(this)">
                    <option value="">${t('common.select')}</option>${stepTypeOptions}
                </select>
            </div>
            <div class="form-item">
                <label>${t('stepdef.form.phase')}${REQUIRED_MARK}</label>
                <select name="phase" required onchange="onStepDefPhaseChange(this)">
                    <option value="ci">${t('stepdef.phase.ci')}</option>
                    <option value="cd">${t('stepdef.phase.cd')}</option>
                </select>
                ${renderStepPhaseWarning()}
            </div>
            <div class="form-item"><label>${t('common.description')}</label><textarea name="description" rows="2"></textarea></div>
            <div class="form-item">
                <label>${t('stepdef.form.timeout')}</label>
                <input type="number" name="timeoutSeconds" value="" min="1" placeholder="${t('stepdef.form.timeoutPlaceholder')}">
            </div>
            <div class="form-item">
                <label>${t('common.status')}</label>
                <select name="status">
                    <option value="1" selected>${t('common.enabled')}</option>
                    <option value="0">${t('common.disabled')}</option>
                </select>
            </div>
            <div style="border-top:1px solid var(--border);padding-top:12px;margin-top:8px;">
                <h4 style="margin:0 0 12px 0;">${t('stepdef.content.title')}</h4>
                <div id="stepDefContentFields"><div style="color:var(--text-3);font-size:13px;">${t('stepdef.content.selectTypeFirst')}</div></div>
            </div>
        </form>
    `;
    window.showModal(t('stepdef.form.createTitle'), content, async () => {
        const form = document.getElementById('createStepDefForm');
        const data = collectStepDefFormData(form);
        if (!data) return;
        if (!await passStepTemplateVarChecks(form)) return;
        try {
            const response = await fetch('/api/pipeline-step-def/create', {
                method: 'POST',
                headers: { 'Content-Type': 'application/json' },
                body: JSON.stringify(data)
            });
            if (response.ok) {
                notify(t('common.createOk'));
                pipelineStepDefCache = [];
                loadStepDefs();
                if (typeof window.closeModal === 'function') {
                    window.closeModal();
                } else if (typeof closeModal === 'function') {
                    closeModal();
                }
            } else {
                notify((t('common.createFailed') + ': ') + await handleApiError(response));
            }
        } catch (e) {
            notify((t('common.createFailed') + ': ') + e.message);
        }
    }, { size: 'ml' });
    wireStepTemplateVarChecks(document.getElementById('createStepDefForm'));
}
window.showCreateStepDefModal = showCreateStepDefModal;

function bindAddStepDefButton() {
    const btn = document.getElementById('addStepDefBtn');
    if (!btn || btn.dataset.bound === '1') {
        return;
    }
    btn.dataset.bound = '1';
    btn.addEventListener('click', function (e) {
        e.preventDefault();
        e.stopPropagation();
        showCreateStepDefModal();
    });
}
if (document.readyState === 'loading') {
    document.addEventListener('DOMContentLoaded', bindAddStepDefButton);
} else {
    bindAddStepDefButton();
}

async function editStepDef(id) {
    try {
        const response = await fetch(`/api/pipeline-step-def/${id}`);
        if (!response.ok) { notify(t('common.loadFailed')); return; }
        const def = await response.json();
        const contentConfig = await refreshContentConfigFromTemplates(def.contentConfig || {});
        const stepTypeOptions = Object.entries(stepTypeLabels()).map(([k, v]) =>
            `<option value="${escapeHtml(k)}" ${def.stepType === k ? 'selected' : ''}>${escapeHtml(v)}</option>`).join('');
        const content = `
            <form id="editStepDefForm" class="tpl-form">
                <div class="form-item"><label>${t('stepdef.form.name')}${REQUIRED_MARK}</label><input type="text" name="name" value="${escapeHtml(def.name || '')}" required></div>
                <div class="form-item">
                    <label>${t('stepdef.form.type')}${REQUIRED_MARK}</label>
                    <select name="stepType" required onchange="onStepDefTypeChange(this)">
                        ${stepTypeOptions}
                    </select>
                </div>
                <div class="form-item">
                    <label>${t('stepdef.form.phase')}${REQUIRED_MARK}</label>
                    <select name="phase" required onchange="onStepDefPhaseChange(this)">
                        <option value="ci" ${def.phase === 'ci' ? 'selected' : ''}>${t('stepdef.phase.ci')}</option>
                        <option value="cd" ${def.phase === 'cd' ? 'selected' : ''}>${t('stepdef.phase.cd')}</option>
                    </select>
                    ${renderStepPhaseWarning()}
                </div>
                <div class="form-item"><label>${t('common.description')}</label><textarea name="description" rows="2">${escapeHtml(def.description || '')}</textarea></div>
                <div class="form-item">
                <label>${t('stepdef.form.timeout')}${REQUIRED_MARK}</label>
                <input type="number" name="timeoutSeconds" value="${def.timeoutSeconds != null ? def.timeoutSeconds : ''}" min="1" required>
            </div>
                <div class="form-item">
                    <label>${t('common.status')}</label>
                    <select name="status">
                        <option value="1" ${def.status !== 0 ? 'selected' : ''}>${t('common.enabled')}</option>
                        <option value="0" ${def.status === 0 ? 'selected' : ''}>${t('common.disabled')}</option>
                    </select>
                </div>
                <div style="border-top:1px solid var(--border);padding-top:12px;margin-top:8px;">
                    <h4 style="margin:0 0 12px 0;">${t('stepdef.content.title')}</h4>
                    <div id="stepDefContentFields">${await buildStepContentFieldsHtml(def.stepType, contentConfig, def.phase)}</div>
                </div>
            </form>
        `;
        showModal(t('stepdef.form.editTitle'), content, async () => {
            const form = document.getElementById('editStepDefForm');
            const data = collectStepDefFormData(form);
            if (!data) return;
            if (!await passStepTemplateVarChecks(form)) return;
            try {
                const resp = await fetch(`/api/pipeline-step-def/${id}`, {
                    method: 'PUT',
                    headers: { 'Content-Type': 'application/json' },
                    body: JSON.stringify(data)
                });
                if (resp.ok) {
                    notify(t('common.updatedOk'));
                    pipelineStepDefCache = [];
                    loadStepDefs();
                    closeModal();
                } else {
                    notify((t('common.updatedFailed') + ': ') + await handleApiError(resp));
                }
            } catch (e) {
                notify((t('common.updatedFailed') + ': ') + e.message);
            }
        }, { size: 'ml' });
        wireStepTemplateVarChecks(document.getElementById('editStepDefForm'));
        applyStepTypePhaseRule(document.getElementById('editStepDefForm'));
        updateStepDefPhaseWarning(document.getElementById('editStepDefForm'));
    } catch (e) {
        notify((t('common.loadFailed') + ': ') + e.message);
    }
}
window.editStepDef = editStepDef;
window.onStepDefTypeChange = onStepDefTypeChange;

async function deleteStepDef(id) {
    if (!await confirmDialog(t('stepdef.msg.deleteConfirm'))) return;
    try {
        const response = await fetch(`/api/pipeline-step-def/${id}`, { method: 'DELETE' });
        if (response.ok) {
            notify(t('common.deleteOk'));
            pipelineStepDefCache = [];
            loadStepDefs();
        } else {
            notify(t('common.deleteFailed') + ': ' + await handleApiError(response), 'error');
        }
    } catch (e) {
        notify(t('common.deleteFailed') + ': ' + e.message, 'error');
    }
}
window.deleteStepDef = deleteStepDef;

// 供 Pipeline 模板使用的步骤下拉选项
// 当前引用的步骤定义已停用或已不存在时保留原值并标注（keptOptionHtml，见 utils.js）；
// missingName：旧数据只有 stepType、找不到对应的步骤定义时，用它显示一项「（已不存在）」
function renderStepDefSelectOptions(phase, selectedId, missingName) {
    const all = window.pipelineStepDefCache || pipelineStepDefCache || [];
    const defs = all.filter(d => d.phase === phase && (d.status === 1 || d.status == null));
    let html = ('<option value="">' + t('stepdef.select') + '</option>');
    if (!defs.length) {
        html += ('<option value="" disabled>' + t('stepdef.selectNone') + '</option>');
    }
    defs.forEach(d => {
        const selected = selectedId != null && String(selectedId) === String(d.id) ? ' selected' : '';
        html += `<option value="${d.id}"${selected}>${escapeHtml(d.name)} (${escapeHtml(getStepTypeLabel(d.stepType))})</option>`;
    });
    const current = selectedId == null ? '' : String(selectedId);
    if (current && !defs.some(d => String(d.id) === current)) {
        const def = all.find(d => String(d.id) === current);
        html += def
            ? keptOptionHtml(current, t('common.optionDisabled', { name: `${def.name} (${getStepTypeLabel(def.stepType)})` }), 'disabled')
            : keptOptionHtml(current, t('common.optionMissing', { name: '#' + current }), 'missing');
    } else if (!current && missingName) {
        html += keptOptionHtml('missing', t('common.optionMissing', { name: missingName }), 'missing');
    }
    return html;
}
window.renderStepDefSelectOptions = renderStepDefSelectOptions;

// ============================================
// 方案 A：流水线步骤差异覆盖（第一期）
// 步骤定义 = 默认；流水线只写差异项；空值 = 不覆盖
// ============================================

/** 第一期允许在流水线侧覆盖的 content_config 键 */
const PIPELINE_STEP_OVERRIDE_KEYS = {
    build: ['buildCommand'],
    docker_build: ['dockerfileTemplateId', 'dockerfileContent'],
    render_template: [
        'deploymentTemplateId', 'deploymentTemplateContent',
        'serviceTemplateId', 'serviceTemplateContent'
    ]
};

function getStepDefById(id) {
    if (id == null || id === '') return null;
    return (window.pipelineStepDefCache || pipelineStepDefCache || [])
        .find(d => String(d.id) === String(id)) || null;
}

function findStepContentField(stepType, key) {
    const fields = stepContentFields()[stepType] || [];
    return fields.find(f => f.key === key) || null;
}

/**
 * 构建流水线步骤「差异配置」面板 HTML。
 * @param {string} stepId DOM step id
 * @param {string} stepType 步骤类型
 * @param {object} overrides 已有 parameters
 * @param {number|null} timeoutOverride 引擎超时覆盖
 * @param {object} defaults 步骤定义默认 contentConfig（作 placeholder）
 * @param {number|null} defaultTimeout 步骤定义默认超时
 */
async function buildPipelineStepOverrideHtml(stepId, stepType, overrides, timeoutOverride, defaults, defaultTimeout) {
    overrides = overrides || {};
    defaults = defaults || {};
    const keys = PIPELINE_STEP_OVERRIDE_KEYS[stepType] || [];
    const parts = [];

    parts.push(`
        <div class="pipeline-step-override" data-step-id="${escapeHtml(stepId)}"
             style="margin-top:10px;padding:10px 12px;background:#f8fafc;border:1px dashed #cbd5e1;border-radius:6px;">
            <div style="display:flex;justify-content:space-between;align-items:center;margin-bottom:8px;">
                <strong style="font-size:12px;color:#334155;">${t('stepdef.override.title')}</strong>
                <span style="font-size:11px;color:#64748b;">${t('stepdef.override.hint')}</span>
            </div>
            <div class="form-item" style="margin:0 0 8px;">
                <label style="font-size:12px;">${t('stepdef.override.timeout')}</label>
                <input type="number" name="override_timeout_${escapeHtml(stepId)}" min="1"
                       value="${escapeHtml(timeoutOverride != null && timeoutOverride >= 1 ? timeoutOverride : '')}"
                       placeholder="${t('stepdef.override.default')} ${escapeHtml(defaultTimeout != null ? defaultTimeout : 60)}"
                       style="width:100%;box-sizing:border-box;font-size:13px;">
            </div>
    `);

    if (!keys.length) {
        parts.push(`<div style="font-size:12px;color:#94a3b8;">${t('stepdef.override.none')}</div></div>`);
        return parts.join('');
    }

    for (const key of keys) {
        const field = findStepContentField(stepType, key) || { key, label: key, type: 'text' };
        const value = overrides[key] != null ? overrides[key] : '';
        const hintDefault = defaults[key] != null ? String(defaults[key]) : '';
        const label = (field.label || key) + t('stepdef.override.suffix');

        if (field.type === 'template-select') {
            const templates = await loadStepTemplates(field.templateType);
            parts.push(`
                <div class="form-item" style="margin:0 0 8px;">
                    <label style="font-size:12px;">${escapeHtml(label)}</label>
                    <select name="override_${escapeHtml(key)}_${escapeHtml(stepId)}"
                            data-override-key="${escapeHtml(key)}"
                            data-content-key="${escapeHtml(field.contentKey || '')}"
                            data-template-type="${escapeHtml(field.templateType || '')}"
                            onchange="onPipelineOverrideTemplateChange(this, ${escapeHtml(JSON.stringify(stepId))})"
                            style="width:100%;font-size:13px;">
                        ${renderTemplateSelectOptions(templates, value, t('stepdef.override.keepDefault'))}
                    </select>
                </div>
            `);
            continue;
        }

        if (field.type === 'textarea' || key.endsWith('Content') || key === 'buildCommand') {
            const ph = hintDefault
                ? t('stepdef.override.keepDefaultSet')
                : (field.placeholder || t('stepdef.override.keepEmpty'));
            const textareaName = `override_${key}_${stepId}`;
            parts.push(`
                <div class="form-item" style="margin:0 0 8px;">
                    <label style="font-size:12px;">${escapeHtml(label)}</label>
                    <textarea name="${escapeHtml(textareaName)}"
                              data-override-key="${escapeHtml(key)}"
                              rows="${escapeHtml(field.rows || 4)}" placeholder="${escapeHtml(ph)}"
                              style="width:100%;box-sizing:border-box;font-family:ui-monospace,SFMono-Regular,Menlo,Monaco,Consolas,monospace;font-size:12px;">${escapeHtml(value)}</textarea>
                    ${appendTemplateVarCheckHtml(textareaName, key)}
                </div>
            `);
            continue;
        }

        parts.push(`
            <div class="form-item" style="margin:0 0 8px;">
                <label style="font-size:12px;">${escapeHtml(label)}</label>
                <input type="text" name="override_${escapeHtml(key)}_${escapeHtml(stepId)}"
                       data-override-key="${escapeHtml(key)}"
                       value="${escapeHtml(value)}"
                       placeholder="${escapeHtml(hintDefault || field.placeholder || t('stepdef.override.keepEmpty'))}"
                       style="width:100%;box-sizing:border-box;font-size:13px;">
            </div>
        `);
    }

    parts.push('</div>');
    return parts.join('');
}

async function onPipelineOverrideTemplateChange(selectEl, stepId) {
    const contentKey = selectEl.getAttribute('data-content-key');
    if (!contentKey) return;
    const stepItem = document.querySelector(`[data-step-id="${stepId}"]`);
    if (!stepItem) return;
    const contentInput = stepItem.querySelector(`[name="override_${contentKey}_${stepId}"]`);
    if (!contentInput) return;
    const templateId = selectEl.value;
    if (!templateId) {
        // 不覆盖模版时，也不强制清空已手写正文（用户可单独覆盖正文）
        return;
    }
    try {
        const response = await fetch(`/api/pipeline-template/${templateId}`);
        if (!response.ok) {
            notify(t('stepdef.msg.templateLoadFailed'));
            return;
        }
        const template = await response.json();
        contentInput.value = template.content || '';
        contentInput.dispatchEvent(new Event('input', { bubbles: true }));
    } catch (e) {
        notify((t('stepdef.msg.templateLoadFailed') + ': ') + e.message);
    }
}
window.onPipelineOverrideTemplateChange = onPipelineOverrideTemplateChange;

/**
 * 根据所选步骤定义刷新差异配置面板。
 */
async function refreshPipelineStepOverridePanel(stepId, preserved) {
    const stepItem = document.querySelector(`[data-step-id="${stepId}"]`);
    if (!stepItem) return;
    const select = stepItem.querySelector(`[name="stepTemplateId_${stepId}"]`);
    let panel = stepItem.querySelector('.pipeline-step-override-host');
    if (!panel) {
        panel = document.createElement('div');
        panel.className = 'pipeline-step-override-host';
        stepItem.appendChild(panel);
    }

    const defId = select ? select.value : '';
    const def = getStepDefById(defId);
    if (!def) {
        panel.innerHTML = '';
        return;
    }

    const overrides = (preserved && preserved.parameters) || {};
    const timeoutOverride = preserved && preserved.timeoutSeconds != null ? preserved.timeoutSeconds : null;
    panel.innerHTML = await buildPipelineStepOverrideHtml(
        stepId,
        def.stepType,
        overrides,
        timeoutOverride,
        def.contentConfig || {},
        def.timeoutSeconds
    );
    wireStepTemplateVarChecks(stepItem.closest('form') || stepItem);
}
window.refreshPipelineStepOverridePanel = refreshPipelineStepOverridePanel;

/**
 * 从步骤 DOM 收集差异覆盖（仅非空值）。
 * @returns {{ parameters: Object, timeoutSeconds: number|null }}
 */
function collectPipelineStepOverrides(stepItem, stepId) {
    const parameters = {};
    const inputs = stepItem.querySelectorAll('[data-override-key]');
    inputs.forEach(input => {
        const key = input.getAttribute('data-override-key');
        if (!key) return;
        const val = (input.value || '').trim();
        if (val) {
            parameters[key] = val;
        }
    });

    let timeoutSeconds = null;
    const timeoutInput = stepItem.querySelector(`[name="override_timeout_${stepId}"]`);
    if (timeoutInput) {
        const raw = (timeoutInput.value || '').trim();
        if (raw) {
            const n = parseInt(raw, 10);
            if (Number.isFinite(n) && n >= 1) {
                timeoutSeconds = n;
            }
        }
    }
    return { parameters, timeoutSeconds };
}
window.collectPipelineStepOverrides = collectPipelineStepOverrides;
window.PIPELINE_STEP_OVERRIDE_KEYS = PIPELINE_STEP_OVERRIDE_KEYS;
window.getStepDefById = getStepDefById;

