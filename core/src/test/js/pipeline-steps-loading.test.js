'use strict';
/**
 * 流水线模版的新建、编辑弹窗：步骤还在逐个加载时点「确定」，不能只保存已加载出来的几步；
 * 提示「还在加载」，弹窗保持打开，加载完再点照常保存全部步骤。
 * fixture：fixtures/pipeline-step-editor.html（真实的 i18n、core.js、utils.js、ui.js、modules/step-def.js、modules/system.js）。
 */
const assert = require('node:assert');
const path = require('path');
const { suite } = require(path.join(__dirname, '..', '..', '..', '..', 'scripts', 'dev', 'frontend-test', 'suite'));

/**
 * 用真实的弹窗（去掉 fixture 自带的步骤容器，避免 id 重复）；步骤定义 1、2 为 CI，3 为 CD；
 * 每一步的差异覆盖面板等 window.__releaseSteps() 才继续，模拟网络慢；写请求记到 __writes
 */
async function setup(page) {
    await page.eval(`(() => {
        ['pipelineCiStepsContainer', 'pipelineCdStepsContainer'].forEach(id => document.getElementById(id).remove());
        const type = PIPELINE_CI_STEP_TYPE_KEYS[0];
        const cdType = Object.keys(stepTypeLabels()).find(k => !PIPELINE_CI_STEP_TYPE_KEYS.includes(k));
        pipelineStepDefCache = [
            { id: 1, name: '拉代码', phase: 'ci', stepType: type, status: 1 },
            { id: 2, name: '构建', phase: 'ci', stepType: type, status: 1 },
            { id: 3, name: '部署', phase: 'cd', stepType: cdType, status: 1 }
        ];
        window.pipelineStepDefCache = pipelineStepDefCache;
        window.loadPipelineStepDefs = () => Promise.resolve(pipelineStepDefCache);
        window.refreshGlobalNodes = () => Promise.resolve();
        window.loadPipelines = () => {};
        window.__toasts = [];
        window.notify = (message) => { window.__toasts.push(String(message)); };
        window.__writes = [];
        window.fetch = (url, opts) => {
            const method = (opts && opts.method) || 'GET';
            if (method === 'GET') {
                return String(url).indexOf('/api/pipeline-template/list') === 0
                    ? Promise.resolve(new Response('[]')) : new Promise(() => {});
            }
            window.__writes.push({ method, url: String(url), body: JSON.parse(opts.body || 'null') });
            return Promise.resolve(new Response('{}', { status: 200 }));
        };
        let release;
        const gate = new Promise(r => { release = r; });
        window.__releaseSteps = () => { release(); return true; };
        const original = window.refreshPipelineStepOverridePanel;
        window.refreshPipelineStepOverridePanel = async (...args) => { await gate; return original(...args); };
        return true;
    })()`);
}

/** 步骤以外的必填项：选一个构建节点和部署节点（与本用例无关，只为让保存走到发请求） */
const fillNodes = (page, formId) => page.eval(`(() => {
    const form = document.getElementById(${JSON.stringify(formId)});
    form.querySelector('#pipelineBuildNodeIdsInput').value = '1';
    const deploy = form.querySelector('[name="deployNodeId"]');
    deploy.insertAdjacentHTML('beforeend', '<option value="2">node-2</option>');
    deploy.value = '2';
    return true;
})()`);

const confirm = page => page.eval(`(async () => { await confirmModal(); return true; })()`);
const settle = page => page.eval(`new Promise(r => setTimeout(() => r(true), 200))`);

suite('流水线模版：步骤没加载完不能保存', '/__test__/core/pipeline-step-editor.html', ({ test }) => {
    test('编辑：步骤还在加载时点「确定」不保存，提示还在加载；加载完再点保存全部 3 步', async page => {
        await setup(page);
        await page.eval(`(showEditPipelineModal({ id: 7, name: 'p', pipelineType: 'cicd', status: 1,
            steps: [{ stepTemplateId: 1, order: 1 }, { stepTemplateId: 2, order: 2 }, { stepTemplateId: 3, order: 3 }] }), true)`);
        await settle(page);
        await confirm(page);
        assert.deepStrictEqual(await page.eval('window.__writes'), []);
        assert.deepStrictEqual(await page.eval('window.__toasts'), [await page.eval(`t('common.stillLoading')`)]);
        assert.strictEqual(await page.eval(`!!document.getElementById('editPipelineForm')`), true);

        await page.eval('window.__releaseSteps()');
        await page.waitFor(`document.querySelectorAll('#modalContainer .pipeline-step-item').length === 3`);
        await settle(page);
        await fillNodes(page, 'editPipelineForm');
        await confirm(page);
        const writes = await page.eval('window.__writes');
        assert.strictEqual(writes.length, 1, JSON.stringify(await page.eval('window.__toasts')));
        assert.deepStrictEqual(writes[0].body.steps.map(s => s.stepTemplateId), [1, 2, 3]);
    });

    test('新建：默认步骤还在加载时点「确定」不保存，提示还在加载', async page => {
        await setup(page);
        await page.eval(`(showAddPipelineModal(), true)`);
        await page.waitFor(`!!document.getElementById('createPipelineForm')`);
        await page.eval(`(document.querySelector('#createPipelineForm [name="name"]').value = 'new', true)`);
        await settle(page);
        await confirm(page);
        assert.deepStrictEqual(await page.eval('window.__writes'), []);
        assert.deepStrictEqual(await page.eval('window.__toasts'), [await page.eval(`t('common.stillLoading')`)]);

        await page.eval('window.__releaseSteps()');
        await page.waitFor(`document.querySelectorAll('#modalContainer .pipeline-step-item').length === 3`);
        await settle(page);
        await fillNodes(page, 'createPipelineForm');
        await confirm(page);
        const writes = await page.eval('window.__writes');
        assert.strictEqual(writes.length, 1, JSON.stringify(await page.eval('window.__toasts')));
        assert.deepStrictEqual(writes[0].body.steps.map(s => s.stepTemplateId), [1, 2, 3]);
    });
});
