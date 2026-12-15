'use strict';
/**
 * 工作视图任务列表拖动调整顺序（每人一份）：
 * - 每行最前面有拖动手柄，只有按住手柄才能拖（点行、选中文字不受影响）；
 * - 松手后先在页面上移过去，再 PUT /api/pipeline-run/task-order/reorder {sourceId, targetId}；
 * - 保存失败提示错误；拖动过程中列表轮询不重绘；
 * - 视图标签页拖动改用同一个公共函数后行为不变。
 * fixture：fixtures/pipeline-run-button.html（真实的 i18n、core.js、utils.js、ui.js、pipeline.js）。
 */
const assert = require('node:assert');
const path = require('path');
const { suite } = require(path.join(__dirname, '..', '..', '..', '..', 'scripts', 'dev', 'frontend-test', 'suite'));

const job = (id, name) => ({ id, serviceId: id, envId: 5, pipelineTemplateId: 8, taskName: name, serviceName: name,
    envName: 'dev', branch: 'main', gitType: 'branch', editable: true, deletable: true, operable: true, building: false,
    latestBuildStatus: 'SUCCESS', latestBuildId: id + 100 });
const JOBS = [job(13, 'cart'), job(12, 'user'), job(11, 'order')];

const setup = (page, reorderOk = true) => page.eval(`(() => {
    window.canPipeline = () => true;
    window.hasPermission = () => true;
    window.canManagePipelineViews = () => true;
    window.__calls = [];
    window.__notes = [];
    window.notify = (msg) => window.__notes.push(String(msg));
    window.fetch = (url, opts) => {
        window.__calls.push([String(url), opts && opts.method, opts && opts.body]);
        if (String(url) === '/api/pipeline-run/task-order/reorder') {
            return Promise.resolve(${reorderOk}
                ? new Response(JSON.stringify({ success: true }), { status: 200 })
                : new Response(JSON.stringify({ message: '无权查看' }), { status: 404, headers: { 'Content-Type': 'application/json' } }));
        }
        return new Promise(() => {});
    };
    renderPipelineJobsTable({ items: ${JSON.stringify(JOBS)}, total: 3, page: 1, totalPages: 1 }, document.getElementById('pipelineJobsView'));
    return true;
})()`);

/** 从 sourceId 行的（手柄或指定元素）拖到 targetId 行 */
const drag = (page, sourceId, targetId, fromHandle = true) => page.eval(`(async () => {
    const box = document.getElementById('pipelineJobsView');
    const row = id => box.querySelector('tr[data-job-id="' + id + '"]');
    const src = row(${sourceId});
    const grab = ${fromHandle} ? src.querySelector('.pipeline-drag-handle') : src.querySelector('.pipeline-col-env');
    grab.dispatchEvent(new MouseEvent('mousedown', { bubbles: true }));
    const dt = new DataTransfer();
    src.dispatchEvent(new DragEvent('dragstart', { bubbles: true, dataTransfer: dt }));
    const dragging = box.dataset.reordering === 'true';
    const target = row(${targetId});
    target.dispatchEvent(new DragEvent('dragover', { bubbles: true, cancelable: true, dataTransfer: dt }));
    const indicator = ['drag-over-before', 'drag-over-after'].filter(c => target.classList.contains(c));
    target.dispatchEvent(new DragEvent('drop', { bubbles: true, cancelable: true, dataTransfer: dt }));
    // 松手后立刻在页面上移过去（之后保存成功会重新加载当前页）
    const order = [...box.querySelectorAll('tbody tr[data-job-id]')].map(tr => Number(tr.getAttribute('data-job-id')));
    src.dispatchEvent(new DragEvent('dragend', { bubbles: true, dataTransfer: dt }));
    await new Promise(r => setTimeout(r, 50));
    return {
        dragging, indicator, order,
        reorderCalls: window.__calls.filter(c => c[0] === '/api/pipeline-run/task-order/reorder'),
        reordering: box.dataset.reordering || null,
        notes: window.__notes
    };
})()`);

suite('工作视图任务列表拖动调整顺序', '/__test__/core/pipeline-run-button.html', ({ test }) => {
    test('每行有拖动手柄；往下拖放在目标之后，并保存 sourceId、targetId', async page => {
        await setup(page);
        const handles = await page.eval(`document.querySelectorAll('#pipelineJobsView tbody .pipeline-drag-handle').length`);
        assert.strictEqual(handles, 3);
        const r = await drag(page, 13, 12);
        assert.strictEqual(r.dragging, true, '拖动中要标记，轮询据此暂停');
        assert.deepStrictEqual(r.indicator, ['drag-over-after']);
        assert.deepStrictEqual(r.order, [12, 13, 11]);
        assert.deepStrictEqual(r.reorderCalls, [['/api/pipeline-run/task-order/reorder', 'PUT', JSON.stringify({ sourceId: 13, targetId: 12 })]]);
        assert.strictEqual(r.reordering, null, '松手后恢复轮询');
        assert.deepStrictEqual(r.notes, []);
        assert.deepStrictEqual(page.errors(), []);
    });

    test('往上拖放在目标之前', async page => {
        await setup(page);
        const r = await drag(page, 11, 13);
        assert.deepStrictEqual(r.indicator, ['drag-over-before']);
        assert.deepStrictEqual(r.order, [11, 13, 12]);
        assert.deepStrictEqual(r.reorderCalls.map(c => c[2]), [JSON.stringify({ sourceId: 11, targetId: 13 })]);
    });

    test('不按手柄拖不动，不发请求', async page => {
        await setup(page);
        const r = await drag(page, 13, 11, false);
        assert.strictEqual(r.dragging, false);
        assert.deepStrictEqual(r.order, [13, 12, 11]);
        assert.deepStrictEqual(r.reorderCalls, []);
    });

    test('保存失败时提示错误', async page => {
        await setup(page, false);
        const r = await drag(page, 13, 11);
        assert.strictEqual(r.reorderCalls.length, 1);
        assert.strictEqual(r.notes.length, 1, JSON.stringify(r.notes));
        const prefix = await page.eval(`t('pipeline.list.reorderFailed')`);
        assert.ok(r.notes[0].startsWith(prefix), r.notes[0]);
    });

    test('视图标签页拖动（公共函数）：仍发 /api/pipeline-view/reorder，顺序为拖动后的 id 列表', async page => {
        const calls = await page.eval(`(async () => {
            window.canManagePipelineViews = () => true;
            window.__calls = [];
            window.fetch = (url, opts) => {
                window.__calls.push([String(url), opts && opts.method, opts && opts.body]);
                return Promise.resolve(new Response('true', { status: 200 }));
            };
            if (!document.getElementById('pipelineViewTabs')) {
                const holder = document.createElement('div');
                holder.id = 'pipelineViewTabs';
                document.body.appendChild(holder);
            }
            pipelineViewCache = [{ id: 1, name: 'dev', envName: 'dev' }, { id: 2, name: 'test', envName: 'test' }, { id: 3, name: 'prod', envName: 'prod' }];
            renderPipelineViewTabs();
            const tab = id => document.querySelector('.pipeline-view-tab[data-view-id="' + id + '"]');
            const dt = new DataTransfer();
            tab(3).dispatchEvent(new DragEvent('dragstart', { bubbles: true, dataTransfer: dt }));
            tab(1).dispatchEvent(new DragEvent('dragover', { bubbles: true, cancelable: true, dataTransfer: dt }));
            tab(1).dispatchEvent(new DragEvent('drop', { bubbles: true, cancelable: true, dataTransfer: dt }));
            await new Promise(r => setTimeout(r, 50));
            return window.__calls.filter(c => c[0] === '/api/pipeline-view/reorder');
        })()`);
        assert.deepStrictEqual(calls, [['/api/pipeline-view/reorder', 'PUT', JSON.stringify([3, 1, 2])]]);
        assert.deepStrictEqual(page.errors(), []);
    });
});
