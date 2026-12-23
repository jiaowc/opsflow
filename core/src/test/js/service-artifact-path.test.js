'use strict';
/**
 * 服务的「构建产物」与步骤的「收集产物到」：
 * - 服务表单：后端服务显示「构建产物」输入框（多模块仓库填模块目录或 jar 路径，留空自动选择），编辑时回显，
 *   提交时去掉首尾空白；留空提交空串，后端据此清空；前端、库类服务隐藏这一项；
 * - 步骤管理：「代码构建」类型多一个「收集产物到」（如 target/app.jar），编辑时回显，留空不提交。
 * fixture：fixtures/modal-layout.html（服务）、fixtures/delete-reject.html（步骤）。
 */
const assert = require('node:assert');
const path = require('path');
const { suite } = require(path.join(__dirname, '..', '..', '..', '..', 'scripts', 'dev', 'frontend-test', 'suite'));

async function stub(page, answers) {
    await page.eval(`(() => {
        currentUser = { authenticated: true, username: 'admin', permissions: ['*'] };
        window.hasPermission = () => true;
        window.notify = () => {};
        window.loadStepDefs = () => Promise.resolve();
        const answers = ${JSON.stringify(answers || {})};
        window.fetch = (url, opts) => {
            const u = String(url);
            if (opts && opts.method && opts.method !== 'GET') return new Promise(() => {});
            const key = Object.keys(answers).sort((a, b) => b.length - a.length).find(k => u.startsWith(k));
            return Promise.resolve(new Response(JSON.stringify(key ? answers[key] : [])));
        };
        return true;
    })()`);
}

const SERVICE = { id: 4, projectId: 1, name: 'ruoyi-auth', serviceType: 'backend', servicePort: 9200,
    gitRepoPath: 'ruoyi/ruoyi-cloud', componentId: 2, ownerUserId: null, status: 1,
    artifactPath: 'ruoyi-auth' };

async function openService(page, script) {
    return page.eval(`(async () => {
        document.getElementById('modalContainer').innerHTML = '';
        await (${script});
        await new Promise(r => setTimeout(r, 200));
        const input = document.querySelector('#modalContainer [name="artifactPath"]');
        const item = input && input.closest('.form-item');
        return input ? { value: input.value, placeholder: input.placeholder, required: input.required,
            visible: !!(item && item.offsetParent) } : null;
    })()`);
}

suite('服务：构建产物', '/__test__/core/modal-layout.html', ({ test }) => {
    test('新建后端服务：有「构建产物」输入框，不是必填，占位说明留空自动选择', async page => {
        await stub(page);
        const box = await openService(page, 'Promise.resolve(showCreateServiceModal())');
        assert.ok(box, '应有构建产物输入框');
        assert.strictEqual(box.value, '');
        assert.strictEqual(box.required, false);
        assert.strictEqual(box.visible, true);
        assert.match(box.placeholder, /ruoyi-auth/);
        assert.deepStrictEqual(page.errors(), []);
    });

    test('编辑服务：回显已保存的构建产物', async page => {
        await stub(page, { '/api/service/4': SERVICE });
        const box = await openService(page, 'editService(4)');
        assert.strictEqual(box.value, 'ruoyi-auth');
    });

    test('前端服务隐藏构建产物，切回后端再显示', async page => {
        await stub(page, { '/api/service/4': SERVICE });
        await openService(page, 'editService(4)');
        const visible = type => page.eval(`(() => {
            const sel = document.querySelector('#editServiceForm [name="serviceType"]');
            sel.value = ${JSON.stringify(type)};
            sel.dispatchEvent(new Event('change', { bubbles: true }));
            return !!document.querySelector('#editServiceForm [name="artifactPath"]').closest('.form-item').offsetParent;
        })()`);
        assert.strictEqual(await visible('frontend'), false);
        assert.strictEqual(await visible('backend'), true);
    });

    test('提交时带上去掉空白的构建产物；留空提交空串', async page => {
        await stub(page, { '/api/service/4': SERVICE });
        await openService(page, 'editService(4)');
        const collect = value => page.eval(`(() => {
            const form = document.querySelector('#editServiceForm');
            form.querySelector('[name="artifactPath"]').value = ${JSON.stringify(value)};
            form.querySelector('[name="componentId"]').innerHTML = '<option value="2" data-url="https://git.example.com" selected>git</option>';
            form.querySelector('[name="projectId"]').innerHTML = '<option value="1" selected>p</option>';
            const data = collectServiceFormData(form, false);
            return data && data.artifactPath;
        })()`);
        assert.strictEqual(await collect('  ruoyi-modules/ruoyi-system '), 'ruoyi-modules/ruoyi-system');
        assert.strictEqual(await collect('   '), '');
    });
});

suite('步骤：收集产物到', '/__test__/core/delete-reject.html', ({ test }) => {
    const BUILD = { id: 2, name: '后端构建', stepType: 'build', phase: 'ci', status: 1, timeoutSeconds: 600,
        contentConfig: { buildCommand: 'set -e; mvn clean package -DskipTests', collectArtifact: 'target/app.jar' } };

    test('代码构建类型有「收集产物到」，编辑时回显', async page => {
        await stub(page, { '/api/pipeline-step-def/2': BUILD });
        await page.eval('(async () => { await editStepDef(2); return true; })()');
        const box = await page.eval(`(() => { const el = document.querySelector('#editStepDefForm [name="content_collectArtifact"]');
            return el ? { value: el.value, placeholder: el.placeholder, required: el.required } : null; })()`);
        assert.ok(box, '应有收集产物输入框');
        assert.strictEqual(box.value, 'target/app.jar');
        assert.strictEqual(box.required, false);
        assert.deepStrictEqual(page.errors(), []);
    });

    test('提交带上收集产物；留空时不提交这个键', async page => {
        await stub(page, { '/api/pipeline-step-def/2': BUILD });
        await page.eval('(async () => { await editStepDef(2); return true; })()');
        const content = value => page.eval(`(() => {
            const form = document.querySelector('#editStepDefForm');
            form.querySelector('[name="content_collectArtifact"]').value = ${JSON.stringify(value)};
            const data = collectStepDefFormData(form);
            const cfg = data && (typeof data.contentConfig === 'string' ? JSON.parse(data.contentConfig) : data.contentConfig);
            return cfg ? ('collectArtifact' in cfg ? cfg.collectArtifact : '<无>') : null;
        })()`);
        assert.strictEqual(await content('target/app.jar'), 'target/app.jar');
        assert.strictEqual(await content(''), '<无>');
    });
});
