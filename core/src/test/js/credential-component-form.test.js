'use strict';
/**
 * 凭据、组件表单和步骤模版缓存：
 * - 组件手填认证可以选「无需认证」，列表里显示中文
 * - 凭据的密码、私钥等密钥字段照原值提交，不去掉首尾空格；用户名照旧 trim
 * - 模版保存后，步骤弹窗用的模版下拉重新请求，不用旧缓存
 * - 钥匙串、组件列表接口失败时显示「加载失败：原因」，不落到空状态
 * fixture：fixtures/edit-forms.html（真实的 i18n、core.js、utils.js、ui.js 和钥匙串、步骤定义、组件、模版模块）。
 */
const assert = require('node:assert');
const path = require('path');
const { suite } = require(path.join(__dirname, '..', '..', '..', '..', 'scripts', 'dev', 'frontend-test', 'suite'));

/** GET 按 gets 里的前缀应答（默认空列表），写请求记下请求体并按 writeStatus 应答 */
async function stub(page, { gets = {}, writeStatus = 200 } = {}) {
    await page.eval(`(() => {
        window.__gets = [];
        window.__writes = [];
        window.__toasts = [];
        window.notify = (message, type) => { window.__toasts.push({ message: String(message), type: type || null }); };
        ['loadCredentials', 'loadComponents'].forEach(n => { window['__real_' + n] = window['__real_' + n] || window[n]; });
        window.fetch = (url, opts) => {
            const method = (opts && opts.method) || 'GET';
            const u = String(url);
            const gets = ${JSON.stringify(gets)};
            if (method === 'GET') {
                window.__gets.push(u);
                const key = Object.keys(gets).find(k => u.startsWith(k));
                const r = key ? gets[key] : { status: 200, body: '[]' };
                return Promise.resolve(new Response(r.body, { status: r.status }));
            }
            window.__writes.push({ method, url: u, body: opts && opts.body ? JSON.parse(opts.body) : null });
            if (u.includes('/check-variables')) {
                return Promise.resolve(new Response('{"passed":true,"used":[],"issues":[]}', { status: 200 }));
            }
            return Promise.resolve(new Response('{"success":true}', { status: ${writeStatus} }));
        };
        return true;
    })()`);
}

const wait = (page, ms = 150) => page.eval(`new Promise(r => setTimeout(() => r(true), ${ms}))`);
const confirm = page => page.eval(`(async () => { await confirmModal(); return true; })()`);

suite('凭据、组件表单与步骤模版缓存', '/__test__/core/edit-forms.html', ({ test }) => {
    test('组件认证方式可以选「无需认证」：保存时 authType 为 none，不带 authConfig', async page => {
        await stub(page);
        await page.eval(`(showAddComponentModal(), true)`);
        await wait(page);
        const options = await page.eval(`[...document.querySelectorAll('#authTypeSelect option')].map(o => o.value + '=' + o.textContent.trim())`);
        assert.ok(options.includes('none=无需认证'), JSON.stringify(options));
        await page.eval(`(() => {
            const form = document.getElementById('createComponentForm');
            form.querySelector('[name="name"]').value = 'gitlab-anon';
            form.querySelector('[name="url"]').value = 'https://gitlab.example.com';
            const sel = document.getElementById('authTypeSelect');
            sel.value = 'none';
            sel.dispatchEvent(new Event('change'));
            return true;
        })()`);
        assert.strictEqual(await page.eval(`document.getElementById('authConfigFields').innerHTML.trim()`), '');
        await confirm(page);
        const writes = await page.eval('window.__writes');
        assert.strictEqual(writes.length, 1, JSON.stringify(writes));
        assert.strictEqual(writes[0].url, '/api/component/create');
        assert.strictEqual(writes[0].body.authType, 'none');
        assert.ok(!('authConfig' in writes[0].body), JSON.stringify(writes[0].body));
    });

    test('组件列表里认证方式为 none 时显示「无需认证」', async page => {
        await stub(page);
        const text = await page.eval(`(() => {
            document.body.insertAdjacentHTML('beforeend', '<table><tbody id="componentList"></tbody></table>');
            renderComponentList([{ id: 1, name: 'gitlab-anon', type: 'gitlab', url: 'https://gitlab.example.com', authType: 'none', status: 1 }]);
            return document.getElementById('componentList').textContent;
        })()`);
        assert.ok(text.includes('无需认证'), text);
        assert.ok(!/\\bnone\\b/.test(text), text);
    });

    test('凭据的密码照原值提交，不去掉首尾空格；用户名照旧 trim', async page => {
        await stub(page);
        await page.eval(`(() => {
            showCreateCredentialModal();
            const form = document.getElementById('createCredentialForm');
            form.querySelector('[name="name"]').value = 'nexus';
            const sel = document.getElementById('credentialTypeSelect');
            sel.value = 'username_password';
            onCredentialTypeChange();
            form.querySelector('[name="username"]').value = ' admin ';
            form.querySelector('[name="password"]').value = ' p@ss ';
            return true;
        })()`);
        await confirm(page);
        const writes = await page.eval('window.__writes');
        assert.strictEqual(writes.length, 1, JSON.stringify(writes));
        assert.deepStrictEqual(writes[0].body.configData, { username: 'admin', password: ' p@ss ' });
    });

    test('凭据的私钥照原值提交，末尾换行不去掉；只有空白的密钥字段不提交', async page => {
        await stub(page);
        const key = '-----BEGIN KEY-----\nabc\n-----END KEY-----\n';
        await page.eval(`(() => {
            showCreateCredentialModal();
            const form = document.getElementById('createCredentialForm');
            form.querySelector('[name="name"]').value = 'deploy-key';
            const sel = document.getElementById('credentialTypeSelect');
            sel.value = 'ssh_key';
            onCredentialTypeChange();
            form.querySelector('[name="username"]').value = 'root';
            form.querySelector('[name="privateKey"]').value = ${JSON.stringify(key)};
            form.querySelector('[name="passphrase"]').value = '   ';
            return true;
        })()`);
        await confirm(page);
        const writes = await page.eval('window.__writes');
        assert.deepStrictEqual(writes[0].body.configData, { username: 'root', privateKey: key });
    });

    test('模版保存后，步骤弹窗用的模版列表重新请求，不用旧缓存', async page => {
        await stub(page);
        await page.eval(`(async () => { await loadStepTemplates('dockerfile'); await loadStepTemplates('dockerfile'); return true; })()`);
        const before = (await page.eval('window.__gets')).filter(u => u.startsWith('/api/pipeline-template/list?type=dockerfile')).length;
        assert.strictEqual(before, 1, '同一类型第二次应该走缓存');
        await page.eval(`(async () => { await showAddPipelineTemplateModal('dockerfile'); return true; })()`);
        await page.eval(`(() => {
            const form = document.getElementById('createPipelineTemplateForm');
            form.querySelectorAll('input[type="text"], textarea').forEach(el => { if (!el.value) el.value = 'x'; });
            return true;
        })()`);
        await confirm(page);
        await wait(page);
        assert.ok((await page.eval('window.__writes')).some(w => w.url === '/api/pipeline-template/create'));
        const count = async () => (await page.eval('window.__gets')).filter(u => u.startsWith('/api/pipeline-template/list?type=dockerfile')).length;
        const mid = await count();
        await page.eval(`(async () => { await loadStepTemplates('dockerfile'); return true; })()`);
        assert.strictEqual(await count(), mid + 1, '模版保存后，步骤下拉取模版应该重新请求');
    });

    for (const c of [
        { name: '钥匙串', id: 'credentialList', url: '/api/credential/list', call: 'loadCredentials()' },
        { name: '组件', id: 'componentList', url: '/api/component/list', call: 'loadComponents()' }
    ]) {
        test(`${c.name}列表返回 500：显示「加载失败：原因」，不是空状态`, async page => {
            await stub(page, { gets: { [c.url]: { status: 500, body: JSON.stringify({ error: 'Internal Server Error', message: '数据库连接超时' }) } } });
            const text = await page.eval(`(async () => {
                document.body.insertAdjacentHTML('beforeend', '<table><tbody id="${c.id}"></tbody></table>');
                await ${c.call};
                return document.getElementById('${c.id}').textContent.trim();
            })()`);
            const expected = await page.eval(`t('common.loadFailedWith', { reason: '数据库连接超时' })`);
            assert.strictEqual(text, expected);
        });
    }

    test('编辑组件可以启用停用的组件：弹窗显示当前状态，保存时带上 status', async page => {
        await stub(page);
        await page.eval(`(showEditComponentModal({ id: 2, name: 'harbor', type: 'harbor', url: 'http://host.docker.internal', authType: 'username_password', status: 0 }), true)`);
        await wait(page);
        const select = await page.eval(`(() => {
            const sel = document.querySelector('#editComponentForm [name="status"]');
            return sel ? { value: sel.value, options: [...sel.options].map(o => o.value + '=' + o.textContent.trim()) } : null;
        })()`);
        assert.deepStrictEqual(select, { value: '0', options: ['1=启用', '0=禁用'] });
        await page.eval(`(() => { document.querySelector('#editComponentForm [name="status"]').value = '1'; return true; })()`);
        await confirm(page);
        const writes = await page.eval('window.__writes');
        assert.strictEqual(writes.length, 1, JSON.stringify(writes));
        assert.strictEqual(writes[0].url, '/api/component/2');
        assert.strictEqual(writes[0].body.status, 1);
    });

    test('组件列表里停用的组件名称旁显示「禁用」，启用的不显示', async page => {
        await stub(page);
        const tags = await page.eval(`(() => {
            document.body.insertAdjacentHTML('beforeend', '<table><tbody id="componentList"></tbody></table>');
            renderComponentList([
                { id: 1, name: 'github', type: 'github', url: 'https://github.com', authType: 'token', status: 1 },
                { id: 2, name: 'harbor', type: 'harbor', url: 'http://host.docker.internal', authType: 'username_password', status: 0 }
            ]);
            return [...document.querySelectorAll('#componentList tr')].map(tr => {
                const tag = tr.cells[0].querySelector('.status-tag.is-off');
                return tag ? tag.textContent.trim() : '';
            });
        })()`);
        assert.deepStrictEqual(tags, ['', '禁用']);
    });
});
