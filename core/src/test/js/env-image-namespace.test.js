'use strict';
/**
 * 环境的「镜像命名空间」（Harbor 项目）：
 * - 新建、编辑环境在 K8s 命名空间下多一个「镜像命名空间」，留空表示与 K8s 命名空间相同，编辑时回显；
 * - 格式不对（大写、/ 等）前端先拦下；
 * - 保存后接口带回 imageNamespaceWarning（镜像仓库里还没有这个项目）时提示出来，但照常保存；
 * - 列表多一列「镜像命名空间」：填了显示填的值，没填灰色显示实际使用的（K8s 命名空间或环境名）。
 * fixture：fixtures/delete-reject.html（表单）、fixtures/row-actions.html（列表）。
 */
const assert = require('node:assert');
const path = require('path');
const { suite } = require(path.join(__dirname, '..', '..', '..', '..', 'scripts', 'dev', 'frontend-test', 'suite'));

const ENV = { id: 3, name: 'test', k8sNamespace: 'ruoyi-test', imageNamespace: 'ruoyi', effectiveImageNamespace: 'ruoyi',
    envType: 'nonprod', status: 1, clusterId: null };

async function stub(page, putResponse) {
    await page.eval(`(() => {
        currentUser = { authenticated: true, username: 'admin', permissions: ['*'] };
        window.hasPermission = () => true;
        window.__toasts = [];
        window.__sent = null;
        window.notify = (m) => { window.__toasts.push(String(m)); };
        window.loadEnvironments = () => Promise.resolve();
        window.loadClustersForSelect = () => Promise.resolve();
        window.fetch = (url, opts) => {
            const u = String(url);
            const method = (opts && opts.method) || 'GET';
            if (method !== 'GET') {
                window.__sent = JSON.parse(opts.body);
                return Promise.resolve(new Response(JSON.stringify(${JSON.stringify(putResponse || ENV)}), { status: 200 }));
            }
            if (u === '/api/env/3') return Promise.resolve(new Response(JSON.stringify(${JSON.stringify(ENV)})));
            return Promise.resolve(new Response('[]'));
        };
        return true;
    })()`);
}

async function openEdit(page) {
    await page.eval(`(async () => { document.getElementById('modalContainer').innerHTML = ''; await editEnv(3); return true; })()`);
}

async function submit(page, value) {
    return page.eval(`(async () => {
        const form = document.querySelector('#modalContainer form');
        form.querySelector('[name="imageNamespace"]').value = ${JSON.stringify(value)};
        document.querySelector('#modalContainer .modal-footer .btn-primary, #modalContainer [data-role="confirm"]').click();
        await new Promise(r => setTimeout(r, 200));
        return { sent: window.__sent, toasts: window.__toasts };
    })()`);
}

suite('环境：镜像命名空间', '/__test__/core/delete-reject.html', ({ test }) => {
    test('新建环境：有「镜像命名空间」输入框，选填，占位说明留空与 K8s 命名空间相同', async page => {
        await stub(page);
        const box = await page.eval(`(async () => {
            document.getElementById('modalContainer').innerHTML = '';
            await showCreateEnvModal();
            const el = document.querySelector('#createEnvForm [name="imageNamespace"]');
            return el ? { value: el.value, required: el.required, placeholder: el.placeholder } : null;
        })()`);
        assert.ok(box, '应有镜像命名空间输入框');
        assert.strictEqual(box.value, '');
        assert.strictEqual(box.required, false);
        assert.match(box.placeholder, /K8s/);
        assert.deepStrictEqual(page.errors(), []);
    });

    test('编辑环境：回显已保存的镜像命名空间；提交带上去掉空白的值，留空提交空串', async page => {
        await stub(page);
        await openEdit(page);
        assert.strictEqual(await page.eval(`document.querySelector('#editEnvForm [name="imageNamespace"]').value`), 'ruoyi');
        assert.strictEqual((await submit(page, ' ruoyi-x ')).sent.imageNamespace, 'ruoyi-x');
        await openEdit(page);
        assert.strictEqual((await submit(page, '  ')).sent.imageNamespace, '');
    });

    test('格式不对时前端拦下，不提交', async page => {
        await stub(page);
        await openEdit(page);
        const r = await submit(page, 'RuoYi/App');
        assert.strictEqual(r.sent, null);
        assert.ok(r.toasts.some(m => /镜像命名空间/.test(m)), JSON.stringify(r.toasts));
    });

    test('镜像仓库里没有这个项目：照常保存，并把提示显示出来', async page => {
        const warning = '镜像仓库里还没有项目「ruoyi-x」，推送镜像前请先建好';
        await stub(page, Object.assign({}, ENV, { imageNamespace: 'ruoyi-x', imageNamespaceWarning: warning }));
        await openEdit(page);
        const r = await submit(page, 'ruoyi-x');
        assert.strictEqual(r.sent.imageNamespace, 'ruoyi-x');
        assert.ok(r.toasts.some(m => m.includes(warning)), JSON.stringify(r.toasts));
    });
});

suite('环境列表：镜像命名空间列', '/__test__/core/row-actions.html', ({ test }) => {
    test('填了显示填的值，没填灰色显示实际使用的', async page => {
        const cells = await page.eval(`(() => {
            window.hasPermission = () => true;
            renderEnvList([
                { id: 3, name: 'test', k8sNamespace: 'ruoyi-test', imageNamespace: 'ruoyi', effectiveImageNamespace: 'ruoyi', status: 1 },
                { id: 4, name: 'dev', k8sNamespace: 'ruoyi-dev', imageNamespace: null, effectiveImageNamespace: 'ruoyi-dev', status: 1 }
            ]);
            return Array.from(document.querySelectorAll('#envList tr')).map(tr => {
                const td = tr.querySelector('[data-col="image-namespace"]');
                return td ? { text: td.textContent.trim(), muted: !!td.querySelector('.text-muted, [data-inherited]') } : null;
            });
        })()`);
        assert.deepStrictEqual(cells[0], { text: 'ruoyi', muted: false });
        assert.strictEqual(cells[1].muted, true);
        assert.ok(cells[1].text.includes('ruoyi-dev'), cells[1].text);
    });
});
