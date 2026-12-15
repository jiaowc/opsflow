'use strict';
/**
 * 工作视图列表的状态：
 * - 轮询只局部刷新时，编辑按钮、「更多」里的删除项和分支下拉的可用状态也跟着任务状态变
 * - 改分支保存期间任务变为不可编辑：保存结束后下拉仍保持禁用
 * - 改分支时缺少必要信息、实际没保存：提示失败并把下拉恢复成原分支，不能当成已保存
 * - 从统计页跳到指定视图：不依赖固定延时，视图列表加载慢也能选中
 * - 反复打开新建流水线任务弹窗：document 上的点击监听不累积
 * fixture：fixtures/pipeline-run-button.html（真实的 i18n、core.js、utils.js、ui.js、pipeline.js、statistics.js）。
 */
const assert = require('node:assert');
const path = require('path');
const { suite } = require(path.join(__dirname, '..', '..', '..', '..', 'scripts', 'dev', 'frontend-test', 'suite'));

const JOB = { id: 11, serviceId: 3, envId: 5, pipelineTemplateId: 8, taskName: 'order-dev', serviceName: 'order',
    envName: 'dev', branch: 'main', gitType: 'branch', editable: true, deletable: true, operable: true, building: false };

/** 全部权限；GET 按 gets 应答（前缀匹配，可带 delay），写请求记下并按 writes 应答；记录 notify */
async function stub(page, { gets = {}, writeStatus = 200, holdWrites = false } = {}) {
    await page.eval(`(() => {
        window.canPipeline = () => true;
        window.hasPermission = () => true;
        window.canManagePipelineViews = () => true;
        window.__toasts = [];
        window.__writes = [];
        window.__held = [];
        window.__releaseWrites = () => { window.__held.splice(0).forEach(fn => fn()); return true; };
        window.notify = (message, type) => { window.__toasts.push({ message: String(message), type: type || null }); };
        const gets = ${JSON.stringify(gets)};
        window.fetch = (url, opts) => {
            const u = String(url);
            const method = (opts && opts.method) || 'GET';
            if (method !== 'GET') {
                window.__writes.push(method + ' ' + u);
                const res = () => new Response('{"success":true}', { status: ${writeStatus} });
                if (${holdWrites}) return new Promise(r => window.__held.push(() => r(res())));
                return Promise.resolve(res());
            }
            const key = Object.keys(gets).find(k => u.startsWith(k));
            if (!key) return Promise.resolve(new Response('[]', { status: 200 }));
            const a = gets[key];
            return new Promise(r => setTimeout(() => r(new Response(a.body, { status: a.status || 200 })), a.delay || 0));
        };
        return true;
    })()`);
}

const render = (page, jobs) => page.eval(`(() => {
    renderPipelineJobsTable({ items: ${JSON.stringify(jobs)}, total: ${jobs.length}, page: 1, totalPages: 1 }, document.getElementById('pipelineJobsView'));
    return true;
})()`);
const patch = (page, jobs) => page.eval(`(() => {
    patchPipelineJobsTable({ items: ${JSON.stringify(jobs)}, total: ${jobs.length}, page: 1, totalPages: 1 }, document.getElementById('pipelineJobsView'));
    return true;
})()`);
const rowState = page => page.eval(`(() => {
    const tr = document.querySelector('#pipelineJobsView tr[data-job-id="11"]');
    const cell = tr.querySelector('.pipeline-git-ref-cell');
    return {
        edit: tr.querySelector('.btn-edit').disabled,
        // 删除在「更多」菜单里（界面改版第 ① 批）：读 ⋯ 按钮上的菜单项
        del: !!JSON.parse(tr.querySelector('.row-more').getAttribute('data-row-menu')).find(i => i.fn === 'deletePipelineTask').disabled,
        cellEditable: cell.getAttribute('data-editable'),
        ref: cell.querySelector('select').disabled
    };
})()`);
const settle = (page, ms = 80) => page.eval(`new Promise(r => setTimeout(() => r(true), ${ms}))`);

suite('工作视图列表的状态', '/__test__/core/pipeline-run-button.html', ({ test }) => {
    test('轮询局部刷新：任务变为不可编辑、不可删除时，编辑、删除按钮和分支下拉跟着禁用；恢复后再放开', async page => {
        await stub(page, { gets: { '/api/build/service/': { body: '["main","dev"]' } } });
        await render(page, [JOB]);
        await settle(page);
        assert.deepStrictEqual(await rowState(page), { edit: false, del: false, cellEditable: 'true', ref: false });
        await patch(page, [Object.assign({}, JOB, { editable: false, deletable: false, operable: false })]);
        assert.deepStrictEqual(await rowState(page), { edit: true, del: true, cellEditable: 'false', ref: true });
        await patch(page, [JOB]);
        assert.deepStrictEqual(await rowState(page), { edit: false, del: false, cellEditable: 'true', ref: false });
    });

    test('改分支保存期间任务开始构建：保存结束后分支下拉仍然禁用', async page => {
        await stub(page, { gets: { '/api/build/service/': { body: '["main","dev"]' } }, holdWrites: true });
        await render(page, [JOB]);
        await settle(page);
        await page.eval(`(() => {
            const sel = document.querySelector('#pipelineJobsView .pipeline-list-git-ref');
            sel.value = 'dev';
            window.__saving = onPipelineListGitRefChange(sel);
            return true;
        })()`);
        await settle(page, 20);
        await patch(page, [Object.assign({}, JOB, { building: true })]);
        await page.eval(`(async () => { window.__releaseWrites(); await window.__saving; return true; })()`);
        assert.strictEqual((await rowState(page)).ref, true);
    });

    test('改分支时缺少环境信息、实际没保存：提示失败，下拉恢复成原分支', async page => {
        await stub(page, { gets: { '/api/build/service/': { body: '["main","dev"]' } } });
        await render(page, [Object.assign({}, JOB, { envId: null })]);
        await settle(page);
        const result = await page.eval(`(async () => {
            const sel = document.querySelector('#pipelineJobsView .pipeline-list-git-ref');
            sel.value = 'dev';
            await onPipelineListGitRefChange(sel);
            return { value: sel.value, current: sel.getAttribute('data-current-branch') };
        })()`);
        assert.deepStrictEqual(await page.eval('window.__writes'), []);
        assert.deepStrictEqual(result, { value: 'main', current: 'main' });
        const toasts = await page.eval('window.__toasts');
        assert.strictEqual(toasts.length, 1, JSON.stringify(toasts));
        assert.ok(toasts[0].message.startsWith(await page.eval(`t('pipeline.ref.updateFailed')`)), toasts[0].message);
    });

    test('从统计页跳到指定视图：视图列表加载慢（超过原来的 80ms 延时）也能选中', async page => {
        const views = [{ id: 1, name: '开发', envId: 5, status: 1 }, { id: 2, name: '生产', envId: 6, status: 1 }];
        await stub(page, { gets: { '/api/pipeline-view/list': { body: JSON.stringify(views), delay: 300 } } });
        await page.eval(`(() => {
            try { localStorage.removeItem('opsflow_pipeline_view_id'); } catch (e) { /* 无痕模式等 */ }
            window.showSection = section => { if (section === 'pipeline') window.__loading = loadPipelineJobsView(); };
            jumpOverviewSection('pipeline', 2);
            return true;
        })()`);
        await page.eval(`(async () => { await window.__loading; await new Promise(r => setTimeout(r, 200)); return true; })()`);
        assert.strictEqual(await page.eval('String(currentPipelineViewId)'), '2');
    });

    test('反复打开、关闭新建流水线任务弹窗：document 上服务下拉的点击监听不累积', async page => {
        await stub(page, { gets: {
            '/api/pipeline/list': { body: JSON.stringify([{ id: 8, name: '后端', pipelineType: 'cicd', status: 1 }]) },
            '/api/build/envs': { body: JSON.stringify([{ id: 5, name: 'dev' }]) }
        } });
        await page.eval(`(() => {
            window.getServicesList = async () => [{ id: 3, name: 'order', serviceCode: 'order', status: 1 }];
            window.__docClicks = [];
            const add = document.addEventListener.bind(document);
            document.addEventListener = (type, fn, opts) => {
                if (type === 'click') window.__docClicks.push(opts && typeof opts === 'object' ? opts.signal || null : null);
                return add(type, fn, opts);
            };
            return true;
        })()`);
        for (let i = 0; i < 3; i++) {
            await page.eval(`(async () => { await showCreatePipelineTaskModal(); await new Promise(r => setTimeout(r, 120)); closeModal(); return true; })()`);
        }
        const live = await page.eval(`window.__docClicks.filter(s => !s || !s.aborted).length`);
        assert.ok(live <= 1, `仍在监听的 document 点击回调有 ${live} 个`);
        const opened = await page.eval(`window.__docClicks.length`);
        assert.ok(opened >= 3, `应该每次打开都初始化一次服务下拉，实际 ${opened} 次`);
    });
});
