'use strict';
/**
 * 组件类型扩展点的额外认证字段 registerComponentType({ ..., authFields: { <认证类型>: [{ name, label, placeholder?, hint?, required? }] } })：
 * - 手动填写认证时，按当前组件类型 + 认证类型在认证字段后面多出这些输入框；切换组件类型或认证类型时跟着出现 / 消失，
 *   切换组件类型不清空已填的内置认证字段；
 * - 保存时收集进 authConfig（去掉首尾空格）；必填项为空时字段标红、不提交；
 * - 编辑时按 authConfig 回填；关联钥匙串时不收集、不校验这些字段；
 * - 没有登记 authFields 的类型，认证字段和原来完全一样。
 * fixture：fixtures/edit-forms.html（真实的 i18n、core.js、utils.js、ui.js 和钥匙串、系统模块）。
 */
const assert = require('node:assert');
const path = require('path');
const { suite } = require(path.join(__dirname, '..', '..', '..', '..', 'scripts', 'dev', 'frontend-test', 'suite'));

/** GET 按前缀应答（默认空列表），写请求记到 __writes */
async function stub(page, gets = {}) {
    await page.eval(`(() => {
        window.__writes = [];
        window.notify = () => {};
        window.loadComponents = () => {};
        const gets = ${JSON.stringify(gets)};
        window.fetch = (url, opts) => {
            const method = (opts && opts.method) || 'GET';
            const u = String(url);
            if (method === 'GET') {
                const key = Object.keys(gets).find(k => u.startsWith(k));
                return Promise.resolve(new Response(key ? JSON.stringify(gets[key]) : '[]', { status: 200 }));
            }
            window.__writes.push({ method, url: u, body: opts && opts.body ? JSON.parse(opts.body) : null });
            return Promise.resolve(new Response('{"success":true}', { status: 200 }));
        };
        registerComponentType({ value: 'demo', label: 'Demo', authFields: {
            token: [{ name: 'username', label: '操作人', placeholder: '填用户名', hint: '写配置时记为修改人', required: true }]
        } });
        return true;
    })()`);
}

const wait = (page, ms = 150) => page.eval(`new Promise(r => setTimeout(() => r(true), ${ms}))`);
const confirm = page => page.eval(`(async () => { await confirmModal(); await new Promise(r => setTimeout(r, 50)); return true; })()`);

/** 设置表单里下拉的值并触发 change */
const pick = (page, formId, selector, value) => page.eval(`(() => {
    const s = document.querySelector('#${formId} ' + ${JSON.stringify(selector)});
    s.value = ${JSON.stringify(value)};
    s.dispatchEvent(new Event('change'));
    return true;
})()`);

/** 认证字段区里输入框的 name 列表 */
const authInputs = (page, formId) => page.eval(`[...document.querySelectorAll('#${formId} #authConfigFields input')].map(i => i.name)`);

const fill = (page, formId, name, value) => page.eval(`(() => {
    const el = document.querySelector('#${formId} input[name=${JSON.stringify(name)}]');
    el.value = ${JSON.stringify(value)};
    el.dispatchEvent(new Event('input', { bubbles: true }));
    return true;
})()`);

suite('组件类型扩展点的额外认证字段 authFields', '/__test__/core/edit-forms.html', ({ test }) => {
    test('没有登记 authFields 的类型：认证字段与原来一致', async page => {
        await stub(page);
        await page.eval(`(showAddComponentModal(), true)`);
        await wait(page);
        await pick(page, 'createComponentForm', 'select[name="type"]', 'gitlab');
        await pick(page, 'createComponentForm', '#authTypeSelect', 'token');
        assert.deepStrictEqual(await authInputs(page, 'createComponentForm'), ['token']);
        await pick(page, 'createComponentForm', '#authTypeSelect', 'username_password');
        assert.deepStrictEqual(await authInputs(page, 'createComponentForm'), ['username', 'password']);
        assert.strictEqual(await page.eval(`document.querySelectorAll('#createComponentForm [data-auth-extra]').length`), 0);
        assert.deepStrictEqual(page.errors(), []);
    });

    test('按组件类型 + 认证类型出现额外字段；切换认证类型、组件类型时跟着出现 / 消失，已填的 Token 不清空', async page => {
        await stub(page);
        await page.eval(`(showAddComponentModal(), true)`);
        await wait(page);
        await pick(page, 'createComponentForm', 'select[name="type"]', 'demo');
        await pick(page, 'createComponentForm', '#authTypeSelect', 'token');
        assert.deepStrictEqual(await authInputs(page, 'createComponentForm'), ['token', 'username']);
        const field = await page.eval(`(() => {
            const input = document.querySelector('#createComponentForm input[name="username"]');
            const item = input.closest('.form-item');
            return { label: item.querySelector('label').textContent.trim(), required: input.required, placeholder: input.placeholder,
                hint: (item.querySelector('small') || {}).textContent };
        })()`);
        assert.ok(field.label.startsWith('操作人'), JSON.stringify(field));
        assert.strictEqual(field.required, true);
        assert.strictEqual(field.placeholder, '填用户名');
        assert.strictEqual(field.hint, '写配置时记为修改人');
        assert.strictEqual(await page.eval(`document.querySelector('#createComponentForm input[name="username"]').closest('.form-item').querySelector('label').innerHTML.includes(REQUIRED_MARK)`), true);

        await pick(page, 'createComponentForm', '#authTypeSelect', 'api_key');
        assert.deepStrictEqual(await authInputs(page, 'createComponentForm'), ['apiKey']);
        await pick(page, 'createComponentForm', '#authTypeSelect', 'token');
        await fill(page, 'createComponentForm', 'token', 'tk-1');
        await fill(page, 'createComponentForm', 'username', 'ops');
        await pick(page, 'createComponentForm', 'select[name="type"]', 'gitlab');
        assert.deepStrictEqual(await authInputs(page, 'createComponentForm'), ['token']);
        assert.strictEqual(await page.eval(`document.querySelector('#createComponentForm input[name="token"]').value`), 'tk-1');
        await pick(page, 'createComponentForm', 'select[name="type"]', 'demo');
        assert.deepStrictEqual(await authInputs(page, 'createComponentForm'), ['token', 'username']);
        assert.deepStrictEqual(page.errors(), []);
    });

    test('保存：必填为空时标红、不提交；填好后收集进 authConfig（去掉首尾空格）', async page => {
        await stub(page);
        await page.eval(`(showAddComponentModal(), true)`);
        await wait(page);
        await fill(page, 'createComponentForm', 'name', 'demo-1');
        await fill(page, 'createComponentForm', 'url', 'http://demo:8070');
        await pick(page, 'createComponentForm', 'select[name="type"]', 'demo');
        await pick(page, 'createComponentForm', '#authTypeSelect', 'token');
        await fill(page, 'createComponentForm', 'token', 'tk-1');
        await confirm(page);
        assert.deepStrictEqual(await page.eval(`window.__writes`), []);
        assert.strictEqual(await page.eval(`document.querySelector('#createComponentForm input[name="username"]').closest('.form-item').classList.contains('is-invalid')`), true);

        await fill(page, 'createComponentForm', 'username', '  ops-admin ');
        await confirm(page);
        const writes = await page.eval(`window.__writes`);
        assert.strictEqual(writes.length, 1, JSON.stringify(writes));
        assert.strictEqual(writes[0].url, '/api/component/create');
        assert.strictEqual(writes[0].body.type, 'demo');
        assert.strictEqual(writes[0].body.authType, 'token');
        assert.deepStrictEqual(writes[0].body.authConfig, { token: 'tk-1', username: 'ops-admin' });
        assert.deepStrictEqual(page.errors(), []);
    });

    test('编辑：按 authConfig 回填额外字段，保存时照样提交', async page => {
        await stub(page);
        await page.eval(`(showEditComponentModal({ id: 6, name: 'demo-1', type: 'demo', url: 'http://demo:8070', status: 1,
            authType: 'token', authConfig: { token: 'tk-1', username: 'ops' } }), true)`);
        await wait(page);
        assert.deepStrictEqual(await authInputs(page, 'editComponentForm'), ['token', 'username']);
        assert.strictEqual(await page.eval(`document.querySelector('#editComponentForm input[name="username"]').value`), 'ops');
        await confirm(page);
        const writes = await page.eval(`window.__writes`);
        assert.strictEqual(writes.length, 1, JSON.stringify(writes));
        assert.strictEqual(writes[0].url, '/api/component/6');
        assert.deepStrictEqual(writes[0].body.authConfig, { token: 'tk-1', username: 'ops' });
        assert.deepStrictEqual(page.errors(), []);
    });

    test('关联钥匙串时不校验、不收集额外字段', async page => {
        await stub(page, { '/api/credential/list': [{ id: 9, name: 'demo-cred', credentialType: 'username_password', status: 1 }] });
        await page.eval(`(showAddComponentModal(), true)`);
        await wait(page);
        await fill(page, 'createComponentForm', 'name', 'demo-2');
        await fill(page, 'createComponentForm', 'url', 'http://demo:8070');
        await pick(page, 'createComponentForm', 'select[name="type"]', 'demo');
        await pick(page, 'createComponentForm', '#authTypeSelect', 'token');
        await wait(page);
        await pick(page, 'createComponentForm', '#componentCredentialSelect', '9');
        await confirm(page);
        const writes = await page.eval(`window.__writes`);
        assert.strictEqual(writes.length, 1, JSON.stringify(writes));
        assert.strictEqual(writes[0].body.credentialId, 9);
        assert.strictEqual(writes[0].body.authConfig, undefined);
        assert.deepStrictEqual(page.errors(), []);
    });
});
