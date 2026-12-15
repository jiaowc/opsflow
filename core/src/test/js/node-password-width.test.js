'use strict';
/**
 * 节点新建/编辑弹窗选「密码」认证时，SSH 密码输入框占满整行（回归：显示密码行时写了内联 display:block，
 * 盖掉 .form-item 的 display:flex + column，输入框退回浏览器默认宽度，只有约 180px）。
 * 规则：显示时清空内联 display（回到 CSS 的 flex），隐藏时才写 none；私钥块同样写法。
 * fixture：fixtures/modal-layout.html（真实的 i18n、core.js、utils.js、ui.js、nodes.js、style.css），浏览器窗口 1280 宽。
 */
const assert = require('node:assert');
const path = require('path');
const { suite } = require(path.join(__dirname, '..', '..', '..', '..', 'scripts', 'dev', 'frontend-test', 'suite'));

/** 换掉 fetch：编辑节点读 /api/node/{id}，其余 GET 返回空数组，写请求不发出 */
async function stub(page, authType) {
    await page.eval(`(() => {
        currentUser = { authenticated: true, username: 'admin', permissions: ['*'] };
        window.hasPermission = () => true;
        window.notify = () => {};
        const node = { id: 2, name: 'build-01', nodeType: 'build', label: 'java', host: '10.0.0.8', port: 22,
            workDir: '/data/opsflow', authType: ${JSON.stringify(authType)}, username: 'root' };
        window.fetch = (url, opts) => {
            if (opts && opts.method && opts.method !== 'GET') return new Promise(() => {});
            return Promise.resolve(new Response(JSON.stringify(String(url).startsWith('/api/node/2') ? node : [])));
        };
        return true;
    })()`);
}

/** 量密码行：内联 display、计算后的 display、行宽和密码框宽 */
function measure(page, rowId) {
    return page.eval(`(() => {
        const row = document.getElementById(${JSON.stringify(rowId)});
        const input = row.querySelector('input[name="password"]');
        return {
            inline: row.style.display,
            computed: getComputedStyle(row).display,
            rowWidth: Math.round(row.getBoundingClientRect().width),
            inputWidth: Math.round(input.getBoundingClientRect().width)
        };
    })()`);
}

function assertFullWidth(state, label) {
    assert.notStrictEqual(state.inline, 'block', label + ' 密码行不应写内联 display:block：' + JSON.stringify(state));
    assert.strictEqual(state.computed, 'flex', label + ' 密码行应保持 .form-item 的 flex：' + JSON.stringify(state));
    assert.ok(state.inputWidth >= state.rowWidth - 2, label + ' 密码框应占满整行：' + JSON.stringify(state));
    assert.ok(state.inputWidth > 400, label + ' 密码框宽度：' + JSON.stringify(state));
}

suite('节点弹窗：SSH 密码输入框占满整行', '/__test__/core/modal-layout.html', ({ test }) => {
    test('新建节点：认证方式选「密码」后，密码框占满整行', async page => {
        await stub(page, 'password');
        await page.eval(`(async () => {
            showCreateNodeModal();
            await new Promise(r => setTimeout(r, 200));
            document.getElementById('nodeAuthType').value = 'password';
            toggleNodeAuthFields();
            return true;
        })()`);
        assertFullWidth(await measure(page, 'nodePasswordFields'), '新建节点');
        assert.deepStrictEqual(page.errors(), []);
    });

    test('编辑节点：已是密码认证，打开时密码框就占满整行', async page => {
        await stub(page, 'password');
        await page.eval(`editNode(2).then(() => new Promise(r => setTimeout(r, 200))).then(() => true)`);
        assertFullWidth(await measure(page, 'editNodePasswordFields'), '编辑节点（初次渲染）');
    });

    test('编辑节点：从私钥切到「密码」后，密码框占满整行；切回私钥时密码行隐藏', async page => {
        await stub(page, 'private_key');
        await page.eval(`editNode(2).then(() => new Promise(r => setTimeout(r, 200))).then(() => true)`);
        assert.strictEqual(await page.eval(`getComputedStyle(document.getElementById('editNodePasswordFields')).display`), 'none');
        await page.eval(`(document.getElementById('editNodeAuthType').value = 'password', toggleEditNodeAuthFields(), true)`);
        assertFullWidth(await measure(page, 'editNodePasswordFields'), '编辑节点（切换）');
        await page.eval(`(document.getElementById('editNodeAuthType').value = 'private_key', toggleEditNodeAuthFields(), true)`);
        const hidden = await page.eval(`({
            password: getComputedStyle(document.getElementById('editNodePasswordFields')).display,
            key: getComputedStyle(document.getElementById('editNodePrivateKeyFields')).display
        })`);
        assert.strictEqual(hidden.password, 'none');
        assert.notStrictEqual(hidden.key, 'none');
    });
});
