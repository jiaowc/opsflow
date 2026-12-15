'use strict';
/**
 * 接口失败时显示后端给的原因，而不是什么都不说、只说「删除失败」，或者把整段 JSON 原样贴出来。
 * 后端错误体是 {"error":"Bad Request","message":"<原因>"}；页面应该显示 message。
 * fixture：fixtures/delete-reject.html（真实的 i18n、core.js、utils.js、ui.js 和流水线、站内信、集群、钥匙串等页面模块）。
 */
const assert = require('node:assert');
const path = require('path');
const { suite } = require(path.join(__dirname, '..', '..', '..', '..', 'scripts', 'dev', 'frontend-test', 'suite'));

const REASON = '名称已存在';
const ERROR_BODY = JSON.stringify({ error: 'Bad Request', message: REASON });

/** 删除：凭据、流水线模版、集群、工作视图 */
const DELETES = [
    { name: '凭据', call: 'deleteCredential(7)', url: '/api/credential/7' },
    { name: '流水线模版', call: 'deletePipeline(7)', url: '/api/pipeline/7' },
    { name: '集群', call: 'deleteCluster(7)', url: '/api/cluster/7' },
    { name: '工作视图', call: 'deletePipelineView(7)', url: '/api/pipeline-view/7' }
];

/** 新建：打开弹窗，空着的输入框随便填，下拉选第一个有值的选项，点「确定」 */
const CREATES = [
    { name: '凭据', open: 'showCreateCredentialModal()', url: '/api/credential/create' },
    { name: '集群', open: 'showCreateClusterModal()', url: '/api/cluster/create' },
    { name: '节点', open: 'showCreateNodeModal()', url: '/api/node/create' },
    { name: '步骤定义', open: 'showCreateStepDefModal()', url: '/api/pipeline-step-def/create' },
    { name: '模版', open: "showAddPipelineTemplateModal('dockerfile')", url: '/api/pipeline-template/create' },
    { name: '工作视图', open: 'showCreatePipelineViewModal()', url: '/api/pipeline-view/create' }
];

/**
 * GET 默认返回空列表（环境列表给一个 dev，工作视图给一个）；写请求和 failUrl 按 status/body 应答。
 * 确认框直接确认；记录 notify；刷新列表类函数换成空函数；模版变量检查接口直接返回通过（另有一条用例单独测它失败时）。
 */
async function stub(page, { status = 400, body = ERROR_BODY, failGet = null, reject = false, keepVarCheck = false } = {}) {
    await page.eval(`(() => {
        window.__writes = [];
        window.__toasts = [];
        window.confirmDialog = () => Promise.resolve(true);
        window.notify = (message, type) => { window.__toasts.push({ message: String(message), type: type || null }); };
        ['loadCredentials', 'loadClusters', 'loadClustersForSelect', 'loadNodes', 'loadNodesForSelect', 'refreshGlobalNodes',
         'loadStepDefs', 'reloadTemplateList', 'loadPipelines', 'loadUsers', 'loadInboxMessages', 'refreshInboxBadge']
            .forEach(n => { window[n] = () => Promise.resolve(); });
        window.canManagePipelineViews = () => true;
        window.fetch = (url, opts) => {
            const method = (opts && opts.method) || 'GET';
            const u = String(url);
            if (${reject}) return Promise.reject(new TypeError('网络连接已断开'));
            if (!${keepVarCheck} && u.includes('/check-variables')) {
                return Promise.resolve(new Response('{"passed":true,"used":[],"issues":[]}', { status: 200 }));
            }
            if (method === 'GET' && !(${JSON.stringify(failGet)} && u.includes(${JSON.stringify(failGet || '')}))) {
                let b = '[]';
                if (u.startsWith('/api/env/list')) b = '[{"id":5,"name":"dev"}]';
                if (u.startsWith('/api/pipeline-view/list')) b = '[{"id":9,"name":"日常","envId":5,"status":1}]';
                return Promise.resolve(new Response(b, { status: 200 }));
            }
            if (method !== 'GET') window.__writes.push(method + ' ' + u);
            return Promise.resolve(new Response(${JSON.stringify(body)}, { status: ${status} }));
        };
        return true;
    })()`);
}

const toasts = page => page.eval('window.__toasts');
const writes = page => page.eval('window.__writes');

async function fillAndConfirm(page) {
    await page.eval(`(async () => {
        await new Promise(r => setTimeout(r, 200));
        const box = document.getElementById('modalContainer');
        box.querySelectorAll('input, textarea').forEach(el => {
            if (['checkbox', 'radio', 'hidden'].includes(el.type)) return;
            if (!el.value) el.value = el.type === 'number' ? '22' : 'x';
        });
        box.querySelectorAll('select').forEach(s => {
            if (!s.value) { const o = [...s.options].find(o => o.value); if (o) s.value = o.value; }
        });
        await confirmModal();
        await new Promise(r => setTimeout(r, 200));
        return true;
    })()`);
}

/** 提示里要有后端原因，不能带 JSON 原文 */
function assertReason(message) {
    assert.ok(message.includes(REASON), `应该包含原因：${message}`);
    assert.ok(!message.includes('{"'), `不应该贴出 JSON 原文：${message}`);
}

suite('接口失败时显示后端原因', '/__test__/core/delete-reject.html', ({ test }) => {
    for (const c of DELETES) {
        test(`删除${c.name}被拒：提示「删除失败: 原因」，错误样式`, async page => {
            await stub(page);
            await page.eval(`(async () => { await ${c.call}; return true; })()`);
            const expected = (await page.eval(`t('common.deleteFailed')`)) + ': ' + REASON;
            assert.deepStrictEqual(await writes(page), ['DELETE ' + c.url]);
            assert.deepStrictEqual(await toasts(page), [{ message: expected, type: 'error' }]);
        });
    }

    for (const c of CREATES) {
        test(`新建${c.name}被拒：提示里是原因，不是 JSON 原文`, async page => {
            await stub(page);
            await page.eval(`(async () => { const r = ${c.open}; if (r && r.then) await r; return true; })()`);
            await fillAndConfirm(page);
            assert.deepStrictEqual(await writes(page), ['POST ' + c.url]);
            const list = await toasts(page);
            assert.strictEqual(list.length, 1, JSON.stringify(list));
            assertReason(list[0].message);
        });
    }

    test('模版变量检查接口失败：检查结果里是原因，不是 JSON 原文', async page => {
        await stub(page, { keepVarCheck: true });
        await page.eval(`(async () => { await showAddPipelineTemplateModal('dockerfile'); return true; })()`);
        await fillAndConfirm(page);
        const text = await page.eval(`document.querySelector('#modalContainer [data-role="tplVarCheckResult"]').textContent`);
        assertReason(text);
    });

    test('工作视图的流水线任务列表返回 500：显示「加载失败: 原因」，不是 JSON 原文', async page => {
        await stub(page, { status: 500, body: JSON.stringify({ error: 'Internal Server Error', message: '数据库连接超时' }), failGet: '/api/pipeline-run/jobs' });
        const text = await page.eval(`(async () => {
            document.body.insertAdjacentHTML('beforeend', '<div id="pipelineJobsView"></div>');
            await renderPipelineListPage();
            return document.getElementById('pipelineJobsView').textContent;
        })()`);
        assert.ok(text.includes('数据库连接超时'), text);
        assert.ok(!text.includes('{"'), text);
    });

    test('站内信全部已读返回 500：提示失败原因，错误样式', async page => {
        await stub(page, { status: 500, body: JSON.stringify({ error: 'Internal Server Error', message: '数据库连接超时' }) });
        await page.eval(`(async () => { await markAllInboxRead(); return true; })()`);
        assert.deepStrictEqual(await writes(page), ['POST /api/inbox/read-all']);
        const list = await toasts(page);
        assert.strictEqual(list.length, 1, JSON.stringify(list));
        assert.ok(list[0].message.includes('数据库连接超时'), list[0].message);
        assert.strictEqual(list[0].type, 'error');
    });

    test('删除时网络异常：提示里带上异常原因（凭据、用户）', async page => {
        await stub(page, { reject: true });
        await page.eval(`(async () => { await deleteCredential(7); await deleteUser(7); return true; })()`);
        const list = await toasts(page);
        assert.strictEqual(list.length, 2, JSON.stringify(list));
        list.forEach(x => assert.ok(x.message.includes('网络连接已断开'), x.message));
    });

    test('对照：删除成功照常提示「删除成功」', async page => {
        await stub(page, { status: 200, body: '{"success":true}' });
        await page.eval(`(async () => { await deleteCredential(7); return true; })()`);
        const expected = await page.eval(`t('common.deleteOk')`);
        assert.deepStrictEqual((await toasts(page)).map(x => x.message), [expected]);
    });
});
