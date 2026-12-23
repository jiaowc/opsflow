'use strict';
/**
 * 新建流水线任务的「保存后立即运行」：
 * - 新建表单有这个勾选框，默认不勾；编辑表单没有；
 * - 不勾：请求带 runNow=false，提示「已保存，需要构建时点运行」，不打开构建详情；
 * - 勾选：请求带 runNow=true，照旧打开这次构建的详情。
 * - 状态 CREATED 显示为「未运行」。
 * fixture：fixtures/pipeline-run-button.html（真实的 i18n、core.js、utils.js、ui.js、pipeline.js）。
 */
const assert = require('node:assert');
const path = require('path');
const { suite } = require(path.join(__dirname, '..', '..', '..', '..', 'scripts', 'dev', 'frontend-test', 'suite'));

/** 打开新建弹窗并把必填项填好；记下写请求、提示和打开详情的调用 */
async function openFilledCreateModal(page) {
    await page.eval(`(async () => {
        window.canPipeline = () => true;
        window.hasPermission = () => true;
        window.__writes = [];
        window.__toasts = [];
        window.__detail = [];
        window.notify = (message) => { window.__toasts.push(String(message)); };
        window.getServicesList = async () => [{ id: 3, name: 'order', code: 'order', status: 1 }];
        window.fetch = (url, opts) => {
            const u = String(url);
            const method = (opts && opts.method) || 'GET';
            if (method !== 'GET') {
                window.__writes.push({ method, url: u, body: opts.body ? JSON.parse(opts.body) : null });
                return Promise.resolve(new Response('{"jobId":41,"jobNumber":"BUILD-41","taskName":"order"}'));
            }
            if (u.startsWith('/api/pipeline/list')) return Promise.resolve(new Response('[{"id":8,"name":"后端","pipelineType":"cicd","status":1}]'));
            if (u.startsWith('/api/build/envs')) return Promise.resolve(new Response('[{"id":5,"name":"dev"}]'));
            return Promise.resolve(new Response('[]'));
        };
        window.loadPipelineJobsView = async () => {};
        window.showPipelineDetail = async (id) => { window.__detail.push(id); };
        await showCreatePipelineTaskModal();
        await new Promise(r => setTimeout(r, 120));
        const form = document.getElementById('createPipelineTaskForm');
        form.querySelector('[name="envId"]').value = '5';
        const service = document.getElementById('pipelineTaskServiceSelect');
        service.value = '3';
        service.dispatchEvent(new Event('change', { bubbles: true }));
        await new Promise(r => setTimeout(r, 50));
        form.querySelector('[name="pipelineTemplateId"]').value = '8';
        const branch = document.getElementById('pipelineTaskBranchSelect');
        branch.insertAdjacentHTML('beforeend', '<option value="main">main</option>');
        branch.value = 'main';
        return true;
    })()`);
}

async function submit(page) {
    await page.eval(`(async () => { await submitCreatePipelineTask(); return true; })()`);
    return page.eval(`({ writes: window.__writes, toasts: window.__toasts, detail: window.__detail })`);
}

suite('新建流水线任务：保存后是否立即运行', '/__test__/core/pipeline-run-button.html', ({ test }) => {
    test('新建表单有「保存后立即运行」，默认不勾', async page => {
        await openFilledCreateModal(page);
        const box = await page.eval(`(() => {
            const cb = document.querySelector('#createPipelineTaskForm [name="runNow"]');
            return cb ? { checked: cb.checked, label: cb.closest('label').textContent.trim() } : null;
        })()`);
        assert.deepStrictEqual(box, { checked: false, label: await page.eval(`t('pipeline.form.runNow')`) });
    });

    test('不勾：请求带 runNow=false，提示已保存，不打开构建详情', async page => {
        await openFilledCreateModal(page);
        const r = await submit(page);
        assert.strictEqual(r.writes.length, 1);
        assert.strictEqual(r.writes[0].url, '/api/build/start');
        assert.strictEqual(r.writes[0].body.runNow, false);
        assert.deepStrictEqual(r.detail, []);
        assert.deepStrictEqual(r.toasts, [await page.eval(`t('pipeline.msg.savedNotRun', { name: 'order' })`)]);
        assert.deepStrictEqual(page.errors(), []);
    });

    test('勾选：请求带 runNow=true，照旧打开这次构建的详情', async page => {
        await openFilledCreateModal(page);
        await page.eval(`(document.querySelector('#createPipelineTaskForm [name="runNow"]').checked = true, true)`);
        const r = await submit(page);
        assert.strictEqual(r.writes[0].body.runNow, true);
        assert.deepStrictEqual(r.detail, [41]);
        assert.deepStrictEqual(page.errors(), []);
    });

    test('状态 CREATED 显示为「未运行」', async page => {
        assert.strictEqual(await page.eval(`formatBuildStatus('CREATED')`), '未运行');
    });
});
