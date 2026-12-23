'use strict';
/**
 * 环境的「拉镜像 Secret 名」（模版变量 ${imagePullSecret}）：
 * - 新建、编辑环境有这个选填项，有说明；留空时灰色占位显示实际使用的名字（新建为默认名，编辑取 effectiveImagePullSecret）；
 * - 编辑时回填填过的值；保存始终带 imagePullSecret（去掉首尾空白，空传 null 表示清空）；
 * - 格式不对（大写、下划线、首尾是 - 或 .、超过 253）前端先拦下，这一项标红，不发请求；
 * - 后端 400 的提示照现有方式显示。
 * fixture：fixtures/delete-reject.html（真实的 i18n、utils.js、ui.js、environments.js）。
 */
const assert = require('node:assert');
const path = require('path');
const { suite } = require(path.join(__dirname, '..', '..', '..', '..', 'scripts', 'dev', 'frontend-test', 'suite'));

const ENV = { id: 3, name: 'prod', k8sNamespace: 'shop-prod', imageNamespace: '', envType: 'prod', status: 1, clusterId: null,
    imagePullSecret: 'aliyun-pull', effectiveImagePullSecret: 'aliyun-pull' };
const INVALID = '拉镜像 Secret 名格式不对：只能包含小写字母、数字、- 和 .，首尾必须是字母或数字，最长 253 个字符';

async function stub(page, env, writeStatus, writeBody) {
    await page.eval(`(() => {
        currentUser = { authenticated: true, username: 'admin', permissions: ['*'] };
        window.hasPermission = () => true;
        window.__toasts = [];
        window.__writes = [];
        window.notify = (m) => { window.__toasts.push(String(m)); };
        window.loadEnvironments = () => Promise.resolve();
        window.loadEnvs = () => Promise.resolve();
        window.loadClustersForSelect = () => Promise.resolve();
        window.fetch = (url, opts) => {
            const u = String(url);
            const method = (opts && opts.method) || 'GET';
            if (method !== 'GET') {
                window.__writes.push({ method, url: u, body: JSON.parse(opts.body) });
                return Promise.resolve(new Response(JSON.stringify(${JSON.stringify(writeBody || { id: 3 })}), { status: ${writeStatus || 200} }));
            }
            if (u === '/api/env/3') return Promise.resolve(new Response(JSON.stringify(${JSON.stringify(env || ENV)})));
            return Promise.resolve(new Response('[]'));
        };
        document.getElementById('modalContainer').innerHTML = '';
        return true;
    })()`);
}

/** 读表单里的这一项 */
const FIELD = form => `(() => {
    const input = document.querySelector('${form} [name="imagePullSecret"]');
    const item = input.closest('.form-item');
    return { label: item.querySelector('label').textContent.trim(), value: input.value, placeholder: input.placeholder,
        hint: item.querySelector('small').textContent, required: input.required };
})()`;

async function confirmWith(page, form, value) {
    return page.eval(`(async () => {
        const f = document.querySelector('${form}');
        const input = f.querySelector('[name="imagePullSecret"]');
        input.value = ${JSON.stringify(value)};
        document.querySelector('#modalContainer .modal-footer .btn-primary, #modalContainer [data-role="confirm"]').click();
        await new Promise(r => setTimeout(r, 200));
        const item = input.closest('.form-item');
        return { writes: window.__writes, toasts: window.__toasts,
            invalid: item.classList.contains('is-invalid') ? item.querySelector('.field-error').textContent : '' };
    })()`);
}

suite('环境：拉镜像 Secret 名', '/__test__/core/delete-reject.html', ({ test }) => {
    test('新建：选填，有说明，占位是默认名；留空传 null，填的值去掉首尾空白', async page => {
        await stub(page);
        await page.eval(`(async () => { await showCreateEnvModal(); return true; })()`);
        assert.deepStrictEqual(await page.eval(FIELD('#createEnvForm')), {
            label: '拉镜像 Secret 名', value: '', placeholder: 'harbor-registry-secret', required: false,
            hint: 'Secret 需要你自己在该环境的命名空间里创建；名字写错或不存在时，私有镜像会拉取失败（ImagePullBackOff），部署日志会提示。节点上已配好仓库凭据的，可以在模版里删掉 imagePullSecrets。'
        });
        await page.eval(`(document.querySelector('#createEnvForm [name="name"]').value = 'uat', true)`);
        let r = await confirmWith(page, '#createEnvForm', '');
        assert.strictEqual(r.writes.length, 1);
        assert.ok('imagePullSecret' in r.writes[0].body);
        assert.strictEqual(r.writes[0].body.imagePullSecret, null);

        await stub(page);
        await page.eval(`(async () => { await showCreateEnvModal(); document.querySelector('#createEnvForm [name="name"]').value = 'uat'; return true; })()`);
        r = await confirmWith(page, '#createEnvForm', '  my-registry.pull  ');
        assert.strictEqual(r.writes[0].body.imagePullSecret, 'my-registry.pull');
        assert.deepStrictEqual(page.errors(), []);
    });

    test('编辑：回填填过的值；没填时占位取 effectiveImagePullSecret；清空传 null', async page => {
        await stub(page);
        await page.eval(`(async () => { await editEnv(3); return true; })()`);
        assert.deepStrictEqual(await page.eval(`(${FIELD('#editEnvForm')}).value`), 'aliyun-pull');

        await stub(page, Object.assign({}, ENV, { imagePullSecret: null, effectiveImagePullSecret: 'harbor-registry-secret' }));
        await page.eval(`(async () => { await editEnv(3); return true; })()`);
        const f = await page.eval(FIELD('#editEnvForm'));
        assert.deepStrictEqual([f.value, f.placeholder], ['', 'harbor-registry-secret']);

        await stub(page);
        await page.eval(`(async () => { await editEnv(3); return true; })()`);
        const r = await confirmWith(page, '#editEnvForm', '');
        assert.strictEqual(r.writes.length, 1);
        assert.strictEqual(r.writes[0].method, 'PUT');
        assert.ok('imagePullSecret' in r.writes[0].body, '编辑保存始终带上这个字段');
        assert.strictEqual(r.writes[0].body.imagePullSecret, null);
    });

    test('格式不对：标红、提示，不发请求；合法的名字照常保存', async page => {
        await stub(page);
        await page.eval(`(async () => { await editEnv(3); return true; })()`);
        for (const bad of ['Aliyun-Pull', 'pull_secret', '-pull', 'pull-', 'pull.', 'a..b', 'a/b', 'a'.repeat(254)]) {
            const r = await confirmWith(page, '#editEnvForm', bad);
            assert.deepStrictEqual(r.writes, [], bad);
            assert.strictEqual(r.invalid, INVALID, bad);
            assert.strictEqual(r.toasts[r.toasts.length - 1], INVALID, bad);
        }
        for (const ok of ['a', 'pull-1', 'reg.example.pull', 'a'.repeat(253)]) {
            await stub(page);
            await page.eval(`(async () => { await editEnv(3); return true; })()`);
            const r = await confirmWith(page, '#editEnvForm', ok);
            assert.strictEqual(r.writes.length, 1, ok.slice(0, 20));
            assert.strictEqual(r.writes[0].body.imagePullSecret, ok);
        }
    });

    test('后端 400：照现有方式显示后端的提示', async page => {
        await stub(page, ENV, 400, { message: '拉镜像 Secret 名格式不对：只能包含小写字母、数字、- 和 .，首尾必须是字母或数字，最长 253 个字符：x' });
        await page.eval(`(async () => { await editEnv(3); return true; })()`);
        const r = await confirmWith(page, '#editEnvForm', 'ok-name');
        assert.strictEqual(r.writes.length, 1);
        assert.ok(r.toasts.some(m => m.includes('拉镜像 Secret 名格式不对：') && m.endsWith('：x')), JSON.stringify(r.toasts));
    });

    test('英文：标签、占位、说明和报错', async page => {
        await page.eval(`(setLocale('en'), true)`);
        await stub(page);
        await page.eval(`(async () => { await showCreateEnvModal(); return true; })()`);
        const f = await page.eval(FIELD('#createEnvForm'));
        assert.deepStrictEqual([f.label, f.placeholder], ['Image pull Secret name', 'harbor-registry-secret']);
        assert.match(f.hint, /^Create the Secret yourself/);
        await page.eval(`(document.querySelector('#createEnvForm [name="name"]').value = 'uat', true)`);
        const r = await confirmWith(page, '#createEnvForm', 'Bad_Name');
        assert.strictEqual(r.invalid, 'Invalid image pull Secret name: use lowercase letters, digits, - and . only, start and end with a letter or digit, at most 253 characters');
        await page.eval(`(setLocale('zh'), true)`);
    });
});
