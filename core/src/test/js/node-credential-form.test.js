'use strict';
/**
 * 节点新建 / 编辑弹窗的「关联凭据」：
 * - 下拉只列已启用的 SSH 账户密码 / SSH 私钥凭据；
 * - 选关联凭据时隐藏用户名、密码、私钥，提交只带 credentialId；没选凭据时提示且不提交；
 * - 编辑已关联凭据的节点，打开时就选中原来的凭据；改回密码认证时不再带 credentialId；
 * - 列表认证方式列显示凭据名称。
 * fixture：fixtures/modal-layout.html（真实的 i18n、core.js、utils.js、ui.js、nodes.js、style.css）。
 */
const assert = require('node:assert');
const path = require('path');
const { suite } = require(path.join(__dirname, '..', '..', '..', '..', 'scripts', 'dev', 'frontend-test', 'suite'));

/** 换掉 fetch：凭据选项、编辑节点详情；写请求记到 window.__sent 并返回成功 */
async function stub(page, node) {
    await page.eval(`(() => {
        currentUser = { authenticated: true, username: 'admin', permissions: ['*'] };
        window.hasPermission = () => true;
        window.__notes = [];
        window.notify = msg => window.__notes.push(String(msg));
        window.__sent = [];
        const credentials = [
            { id: 7, name: 'prod-ssh', credentialType: 'ssh_key', status: 1 },
            { id: 8, name: 'old-ssh', credentialType: 'ssh_password', status: 0 },
            { id: 9, name: 'k8s', credentialType: 'kubeconfig', status: 1 },
            { id: 10, name: 'qa-ssh', credentialType: 'ssh_password', status: 1 }
        ];
        const node = ${JSON.stringify(node || null)};
        window.fetch = (url, opts) => {
            url = String(url);
            if (opts && opts.method && opts.method !== 'GET') {
                window.__sent.push({ url, method: opts.method, body: JSON.parse(opts.body) });
                return Promise.resolve(new Response(JSON.stringify({ id: 1 })));
            }
            if (url.startsWith('/api/credential/options')) return Promise.resolve(new Response(JSON.stringify(credentials)));
            if (node && url.startsWith('/api/node/' + node.id)) return Promise.resolve(new Response(JSON.stringify(node)));
            return Promise.resolve(new Response('[]'));
        };
        return true;
    })()`);
}

const wait = ms => `new Promise(r => setTimeout(r, ${ms}))`;

function visibility(page, prefix) {
    return page.eval(`(() => {
        const shown = id => getComputedStyle(document.getElementById(id)).display !== 'none';
        return {
            credential: shown('${prefix}CredentialFields'),
            username: shown('${prefix}UsernameField'),
            password: shown('${prefix}PasswordFields'),
            key: shown('${prefix}PrivateKeyFields'),
            options: Array.from(document.querySelectorAll('#${prefix}CredentialFields select option'))
                .filter(o => o.value).map(o => o.value + ':' + o.textContent),
            selected: document.querySelector('#${prefix}CredentialFields select').value
        };
    })()`);
}

suite('节点弹窗：关联凭据', '/__test__/core/modal-layout.html', ({ test }) => {
    test('新建节点：只列已启用的 SSH 凭据；选关联凭据后隐藏用户名和密钥，提交只带凭据 ID', async page => {
        await stub(page);
        await page.eval(`(async () => {
            await showCreateNodeModal();
            await ${wait(100)};
            const form = document.getElementById('createNodeForm');
            form.name.value = 'build-9';
            form.nodeType.value = 'build';
            form.host.value = '10.0.0.9';
            form.username.value = 'should-not-send';
            document.getElementById('nodeAuthType').value = 'credential';
            toggleNodeAuthFields();
            return true;
        })()`);
        const v = await visibility(page, 'node');
        assert.deepStrictEqual(v.options.map(o => o.split(':')[0]), ['7', '10'], JSON.stringify(v.options));
        assert.strictEqual(v.credential, true);
        assert.strictEqual(v.username, false);
        assert.strictEqual(v.password, false);
        assert.strictEqual(v.key, false);

        // 没选凭据：提示，不提交
        await page.eval(`(confirmModal(), ${wait(100)}).then(() => true)`);
        assert.strictEqual(await page.eval(`window.__sent.length`), 0);
        assert.ok((await page.eval(`window.__notes`)).some(n => n.includes('请选择凭据') || n.includes('select a credential')));

        await page.eval(`(document.querySelector('#nodeCredentialFields select').value = '7', confirmModal(), ${wait(200)}).then(() => true)`);
        const sent = await page.eval(`window.__sent`);
        assert.strictEqual(sent.length, 1, JSON.stringify(sent));
        assert.strictEqual(sent[0].url, '/api/node/create');
        assert.strictEqual(sent[0].body.authType, 'credential');
        assert.strictEqual(sent[0].body.credentialId, 7);
        assert.ok(!('username' in sent[0].body) && !('password' in sent[0].body) && !('privateKey' in sent[0].body),
            JSON.stringify(sent[0].body));
        assert.deepStrictEqual(page.errors(), []);
    });

    test('新建节点：切回密码认证时用户名重新显示且必填，提交不带凭据 ID', async page => {
        await stub(page);
        await page.eval(`(async () => {
            await showCreateNodeModal();
            await ${wait(100)};
            const form = document.getElementById('createNodeForm');
            form.name.value = 'build-9';
            form.nodeType.value = 'build';
            form.host.value = '10.0.0.9';
            document.getElementById('nodeAuthType').value = 'credential';
            toggleNodeAuthFields();
            document.querySelector('#nodeCredentialFields select').value = '10';
            document.getElementById('nodeAuthType').value = 'password';
            toggleNodeAuthFields();
            form.username.value = 'root';
            form.password.value = 'x';
            return true;
        })()`);
        const v = await visibility(page, 'node');
        assert.strictEqual(v.credential, false);
        assert.strictEqual(v.username, true);
        assert.strictEqual(await page.eval(`document.querySelector('#nodeUsernameField input').required`), true);
        await page.eval(`(confirmModal(), ${wait(200)}).then(() => true)`);
        const sent = await page.eval(`window.__sent`);
        assert.strictEqual(sent.length, 1);
        assert.strictEqual(sent[0].body.username, 'root');
        assert.ok(!('credentialId' in sent[0].body), JSON.stringify(sent[0].body));
    });

    test('编辑节点：已关联凭据时打开就选中原凭据，用户名隐藏；保存只带凭据 ID', async page => {
        await stub(page, { id: 3, name: 'build-3', nodeType: 'build', host: '10.0.0.3', port: 22,
            authType: 'credential', credentialId: 10, credentialName: 'qa-ssh', username: 'deploy' });
        await page.eval(`editNode(3).then(() => ${wait(200)}).then(() => true)`);
        const v = await visibility(page, 'editNode');
        assert.strictEqual(v.selected, '10');
        assert.strictEqual(v.credential, true);
        assert.strictEqual(v.username, false);
        await page.eval(`(confirmModal(), ${wait(200)}).then(() => true)`);
        const sent = await page.eval(`window.__sent`);
        assert.strictEqual(sent.length, 1, JSON.stringify(sent));
        assert.strictEqual(sent[0].url, '/api/node/3');
        assert.strictEqual(sent[0].body.credentialId, 10);
        assert.ok(!('username' in sent[0].body), JSON.stringify(sent[0].body));
    });

    test('列表：认证方式列显示凭据名称，凭据已删除时显示已删除', async page => {
        await stub(page);
        const texts = await page.eval(`(() => [
            nodeAuthTypeText({ authType: 'credential', credentialName: 'qa-ssh' }),
            nodeAuthTypeText({ authType: 'credential' }),
            nodeAuthTypeText({ authType: 'password' })
        ])()`);
        assert.ok(texts[0].includes('qa-ssh'), texts[0]);
        assert.ok(texts[1].includes('已删除') || texts[1].includes('deleted'), texts[1]);
        assert.ok(!texts[2].includes('qa-ssh'));
    });
});
