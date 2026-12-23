'use strict';
/**
 * 副本数（模版变量 ${replicas}）的前端：
 * - 环境新建 / 编辑多一个选填的「默认副本数」，留空传 null（编辑时表示清空），0 ~ 100 以外前端先拦下；
 * - 流水线任务新建 / 编辑多一个选填的「副本数」，留空时灰色占位「跟随环境（N）」，N 是所选环境的默认副本数（没设为 1），
 *   换环境跟着变；编辑时回填任务自己设的值，没设时 N 取接口算好的 effectiveReplicas；提交时始终带 replicas（空为 null）；
 * - 内置 Deployment 骨架写 replicas: ${replicas}。
 * fixture：fixtures/delete-reject.html（真实的 i18n、utils.js、ui.js、environments.js、pipeline.js、template.js）。
 */
const assert = require('node:assert');
const path = require('path');
const { suite } = require(path.join(__dirname, '..', '..', '..', '..', 'scripts', 'dev', 'frontend-test', 'suite'));

const ENV = { id: 3, name: 'test', k8sNamespace: 'ruoyi-test', imageNamespace: '', envType: 'nonprod', status: 1,
    clusterId: null, defaultReplicas: 3 };

/** 打桩：记下写请求和提示；GET 按地址返回 */
async function stub(page, gets) {
    await page.eval(`(() => {
        currentUser = { authenticated: true, username: 'admin', permissions: ['*'] };
        window.hasPermission = () => true;
        window.canPipeline = () => true;
        window.__toasts = [];
        window.__writes = [];
        window.notify = (m) => { window.__toasts.push(String(m)); };
        window.loadEnvironments = () => Promise.resolve();
        window.loadEnvs = () => Promise.resolve();
        window.loadClustersForSelect = () => Promise.resolve();
        window.loadPipelineJobsView = async () => {};
        window.showPipelineDetail = async () => {};
        window.getServicesList = async () => [{ id: 7, name: 'order', code: 'order', status: 1 }];
        const gets = ${JSON.stringify(gets || {})};
        window.fetch = (url, opts) => {
            const u = String(url);
            const method = (opts && opts.method) || 'GET';
            if (method !== 'GET') {
                window.__writes.push({ method, url: u, body: opts.body ? JSON.parse(opts.body) : null });
                return Promise.resolve(new Response('{"id":3,"jobId":41,"jobNumber":"BUILD-41","taskName":"order"}', { status: 200 }));
            }
            const key = Object.keys(gets).find(k => u.startsWith(k));
            return Promise.resolve(new Response(key ? JSON.stringify(gets[key]) : '[]'));
        };
        document.getElementById('modalContainer').innerHTML = '';
        return true;
    })()`);
}

/** 填副本数并点确定，返回写请求、提示和副本数这一项的错误 */
async function confirmWith(page, formSelector, name, value) {
    return page.eval(`(async () => {
        const form = document.querySelector(${JSON.stringify(formSelector)});
        const input = form.querySelector('[name="${name}"]');
        input.value = ${JSON.stringify(value)};
        document.querySelector('#modalContainer .modal-footer .btn-primary, #modalContainer [data-role="confirm"]').click();
        await new Promise(r => setTimeout(r, 200));
        const item = input.closest('.form-item');
        return { writes: window.__writes, toasts: window.__toasts,
            invalid: item.classList.contains('is-invalid') ? item.querySelector('.field-error').textContent : '' };
    })()`);
}

const PIPELINE_GETS = {
    '/api/pipeline/list': [{ id: 8, name: '后端', pipelineType: 'cicd', status: 1 }],
    '/api/build/envs': [{ id: 5, name: 'dev', defaultReplicas: 3 }, { id: 6, name: 'test', defaultReplicas: null }, { id: 9, name: 'old' }],
    '/api/build/service/7/branches': ['main']
};

/** 打开新建流水线任务并填好必填项（环境 dev） */
async function openCreatePipeline(page) {
    await stub(page, PIPELINE_GETS);
    await page.eval(`(async () => {
        await showCreatePipelineTaskModal();
        await new Promise(r => setTimeout(r, 150));
        const form = document.getElementById('createPipelineTaskForm');
        const env = form.querySelector('[name="envId"]');
        env.value = '5';
        env.dispatchEvent(new Event('change', { bubbles: true }));
        const service = document.getElementById('pipelineTaskServiceSelect');
        service.value = '7';
        service.dispatchEvent(new Event('change', { bubbles: true }));
        await new Promise(r => setTimeout(r, 50));
        form.querySelector('[name="pipelineTemplateId"]').value = '8';
        const branch = document.getElementById('pipelineTaskBranchSelect');
        branch.insertAdjacentHTML('beforeend', '<option value="main">main</option>');
        branch.value = 'main';
        return true;
    })()`);
}

const placeholder = page => page.eval(`document.querySelector('#modalContainer [name="replicas"]').placeholder`);

suite('副本数：环境默认副本数、流水线任务副本数', '/__test__/core/delete-reject.html', ({ test }) => {
    test('新建环境：「默认副本数」选填，有说明；留空传 null，填 0 传 0', async page => {
        await stub(page);
        const field = await page.eval(`(async () => {
            await showCreateEnvModal();
            const input = document.querySelector('#createEnvForm [name="defaultReplicas"]');
            const item = input.closest('.form-item');
            return { label: item.querySelector('label').textContent.trim(), hint: item.querySelector('small').textContent,
                value: input.value, required: input.required };
        })()`);
        assert.deepStrictEqual(field, { label: '默认副本数', value: '', required: false,
            hint: '选填，0 ~ 100。模版用了 ${replicas} 才生效，留空为 1；流水线任务没设副本数时用它' });

        await page.eval(`(document.querySelector('#createEnvForm [name="name"]').value = 'uat', true)`);
        let r = await confirmWith(page, '#createEnvForm', 'defaultReplicas', '');
        assert.strictEqual(r.writes.length, 1);
        assert.ok('defaultReplicas' in r.writes[0].body);
        assert.strictEqual(r.writes[0].body.defaultReplicas, null);

        await stub(page);
        await page.eval(`(async () => { await showCreateEnvModal(); document.querySelector('#createEnvForm [name="name"]').value = 'uat'; return true; })()`);
        r = await confirmWith(page, '#createEnvForm', 'defaultReplicas', '0');
        assert.strictEqual(r.writes[0].body.defaultReplicas, 0);
    });

    test('编辑环境：回填原值；清空传 null（清空），超出 0 ~ 100 或小数不发请求并标红', async page => {
        await stub(page, { '/api/env/3': ENV });
        await page.eval(`(async () => { await editEnv(3); return true; })()`);
        assert.strictEqual(await page.eval(`document.querySelector('#editEnvForm [name="defaultReplicas"]').value`), '3');

        for (const bad of ['101', '1.5', '-1']) {
            const r = await confirmWith(page, '#editEnvForm', 'defaultReplicas', bad);
            assert.deepStrictEqual(r.writes, [], bad);
            assert.strictEqual(r.invalid, '副本数必须是 0 ~ 100 之间的整数，或者留空', bad);
        }
        const r = await confirmWith(page, '#editEnvForm', 'defaultReplicas', '');
        assert.strictEqual(r.writes.length, 1);
        assert.strictEqual(r.writes[0].method, 'PUT');
        assert.ok('defaultReplicas' in r.writes[0].body);
        assert.strictEqual(r.writes[0].body.defaultReplicas, null);
        assert.deepStrictEqual(page.errors(), []);
    });

    test('新建流水线任务：留空时占位「跟随环境（N）」，N 跟着所选环境变；提交带 replicas: null', async page => {
        await openCreatePipeline(page);
        assert.strictEqual(await placeholder(page), '跟随环境（3）');
        const change = id => page.eval(`(() => {
            const env = document.querySelector('#createPipelineTaskForm [name="envId"]');
            env.value = '${id}';
            env.dispatchEvent(new Event('change', { bubbles: true }));
            return document.querySelector('#createPipelineTaskForm [name="replicas"]').placeholder;
        })()`);
        assert.strictEqual(await change(6), '跟随环境（1）', '环境没设默认副本数时为 1');
        assert.strictEqual(await change(9), '跟随环境（1）', '接口没带 defaultReplicas 时按 1');
        assert.strictEqual(await change(''), '跟随环境');
        await change(5);
        const hint = await page.eval(`document.querySelector('#createPipelineTaskForm [name="replicas"]').closest('.form-item').querySelector('small').textContent`);
        assert.strictEqual(hint, '选填，0 ~ 100，留空跟随环境的默认副本数。只对模版用了 ${replicas} 的部署生效，下次部署生效');

        await page.eval(`(async () => { await submitCreatePipelineTask(); return true; })()`);
        const writes = await page.eval(`window.__writes`);
        assert.strictEqual(writes.length, 1);
        assert.strictEqual(writes[0].url, '/api/build/start');
        assert.ok('replicas' in writes[0].body);
        assert.strictEqual(writes[0].body.replicas, null);
        assert.ok(!writes[0].body.buildParameters, '不再用 buildParameters.Replicas');
    });

    test('新建流水线任务：填 5 传 5；填 200 不发请求并标红', async page => {
        await openCreatePipeline(page);
        let r = await page.eval(`(async () => {
            document.querySelector('#createPipelineTaskForm [name="replicas"]').value = '200';
            await submitCreatePipelineTask();
            const item = document.querySelector('#createPipelineTaskForm [name="replicas"]').closest('.form-item');
            return { writes: window.__writes.length, invalid: item.classList.contains('is-invalid') };
        })()`);
        assert.deepStrictEqual(r, { writes: 0, invalid: true });
        r = await page.eval(`(async () => {
            document.querySelector('#createPipelineTaskForm [name="replicas"]').value = '5';
            await submitCreatePipelineTask();
            return window.__writes.map(w => w.body.replicas);
        })()`);
        assert.deepStrictEqual(r, [5]);
    });

    test('编辑流水线任务：回填任务自己的副本数；没设时占位取 effectiveReplicas；清空传 null', async page => {
        const job = { id: 41, envId: 9, serviceId: 7, pipelineTemplateId: 8, branch: 'main', gitType: 'branch', editable: true,
            replicas: null, effectiveReplicas: 4, replicasSource: 'env' };
        await stub(page, Object.assign({ '/api/pipeline-run/41': job }, PIPELINE_GETS));
        await page.eval(`(async () => { await openPipelineTaskModal(41); await new Promise(r => setTimeout(r, 150)); return true; })()`);
        const field = await page.eval(`(() => { const i = document.querySelector('#editPipelineTaskForm [name="replicas"]'); return [i.value, i.placeholder]; })()`);
        assert.deepStrictEqual(field, ['', '跟随环境（4）'], '环境 old 的下拉数据没带 defaultReplicas，用接口算好的值');

        await stub(page, Object.assign({ '/api/pipeline-run/41': Object.assign({}, job, { envId: 5, replicas: 2, effectiveReplicas: 2, replicasSource: 'task' }) }, PIPELINE_GETS));
        await page.eval(`(async () => { await openPipelineTaskModal(41); await new Promise(r => setTimeout(r, 150)); return true; })()`);
        const edited = await page.eval(`(() => { const i = document.querySelector('#editPipelineTaskForm [name="replicas"]'); return [i.value, i.placeholder]; })()`);
        assert.deepStrictEqual(edited, ['2', '跟随环境（3）']);
        await page.eval(`(async () => {
            document.querySelector('#editPipelineTaskForm [name="replicas"]').value = '';
            await submitEditPipelineTask();
            return true;
        })()`);
        const writes = await page.eval(`window.__writes`);
        assert.strictEqual(writes.length, 1, JSON.stringify(await page.eval(`window.__toasts`)));
        assert.strictEqual(writes[0].method, 'PUT');
        assert.ok('replicas' in writes[0].body);
        assert.strictEqual(writes[0].body.replicas, null);
    });

    test('内置 Deployment 骨架的副本数写 ${replicas}', async () => {
        // 骨架常量在 template.js 的 IIFE 里，页面上拿不到，直接读源码
        const js = require('fs').readFileSync(path.join(__dirname, '..', '..', 'main', 'resources', 'static', 'js', 'modules', 'template.js'), 'utf8');
        const deployment = js.slice(js.indexOf('deployment: {'), js.indexOf('service: {'));
        assert.match(deployment, /^ {2}replicas: \\\$\{replicas\}$/m);
        assert.doesNotMatch(deployment, /replicas: 1/);
    });

    test('英文：标签、占位和报错', async page => {
        await page.eval(`(setLocale('en'), true)`);
        await openCreatePipeline(page);
        assert.strictEqual(await placeholder(page), 'Follow environment (3)');
        const label = await page.eval(`document.querySelector('#createPipelineTaskForm [name="replicas"]').closest('.form-item').querySelector('label').textContent.trim()`);
        assert.strictEqual(label, 'Replicas');
        await page.eval(`(async () => { document.querySelector('#createPipelineTaskForm [name="replicas"]').value = '101'; await submitCreatePipelineTask(); return true; })()`);
        const err = await page.eval(`document.querySelector('#createPipelineTaskForm .field-error').textContent`);
        assert.strictEqual(err, 'Replicas must be a whole number from 0 to 100, or left empty');
        await page.eval(`(setLocale('zh'), true)`);
    });
});
