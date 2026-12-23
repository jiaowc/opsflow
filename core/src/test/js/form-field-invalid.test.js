'use strict';
/**
 * 字段级校验提示和公共分页：
 * - 新建流水线任务缺哪一项，就把那一项标红（.form-item.is-invalid、aria-invalid）、在字段下方写明原因并聚焦，不发请求；
 *   用户改了这一项后红框去掉
 * - 分页函数挪到 utils.js 后，流水线列表的分页栏和每页条数下拉输出与原来一致
 * fixture：fixtures/pipeline-run-button.html（真实的 i18n、core.js、utils.js、ui.js、pipeline.js）。
 */
const assert = require('node:assert');
const path = require('path');
const { suite } = require(path.join(__dirname, '..', '..', '..', '..', 'scripts', 'dev', 'frontend-test', 'suite'));

// 改动前 pipeline.js 里 renderPageSizeSelect(20, …)、renderPaginationBar(2, 5, 90, …) 的输出（空白合并后）
const PAGE_SIZE_SNAPSHOT = "<label style=\"font-size:13px;color:#6b7280;display:inline-flex;align-items:center;gap:6px;\"> 每页 <select onchange=\"window.changePipelineListPageSize(parseInt(this.value, 10))\" style=\"padding:4px 8px;\"> <option value=\"10\" >10</option> <option value=\"20\" selected>20</option> <option value=\"50\" >50</option> </select> 条 </label>";
const PAGINATION_SNAPSHOT = "<div style=\"display:flex;justify-content:space-between;align-items:center;margin-top:12px;flex-wrap:wrap;gap:8px;\"> <span style=\"font-size:13px;color:#6b7280;\">共 90 条，第 2 / 5 页</span> <div style=\"display:flex;gap:8px;\"> <button class=\"btn-secondary\" style=\"padding:4px 12px;font-size:12px;\" onclick=\"window.gotoPipelineListPage(1)\">上一页</button> <button class=\"btn-secondary\" style=\"padding:4px 12px;font-size:12px;\" onclick=\"window.gotoPipelineListPage(3)\">下一页</button> </div> </div>";

async function openCreateModal(page) {
    await page.eval(`(async () => {
        window.canPipeline = () => true;
        window.hasPermission = () => true;
        window.__writes = [];
        window.__toasts = [];
        window.notify = (message, type) => { window.__toasts.push(String(message)); };
        window.getServicesList = async () => [{ id: 3, name: 'order', code: 'order', status: 1 }];
        window.fetch = (url, opts) => {
            const u = String(url);
            const method = (opts && opts.method) || 'GET';
            if (method !== 'GET') { window.__writes.push(method + ' ' + u); return Promise.resolve(new Response('{}')); }
            if (u.startsWith('/api/pipeline/list')) return Promise.resolve(new Response('[{"id":8,"name":"后端","pipelineType":"cicd","status":1}]'));
            if (u.startsWith('/api/build/envs')) return Promise.resolve(new Response('[{"id":5,"name":"dev"}]'));
            return Promise.resolve(new Response('[]'));
        };
        await showCreatePipelineTaskModal();
        await new Promise(r => setTimeout(r, 120));
        const form = document.getElementById('createPipelineTaskForm');
        form.querySelector('[name="envId"]').value = '5';
        const service = document.getElementById('pipelineTaskServiceSelect');
        service.value = '3';
        service.dispatchEvent(new Event('change', { bubbles: true }));
        await new Promise(r => setTimeout(r, 50));
        return true;
    })()`);
}

const fieldState = (page, selector) => page.eval(`(() => {
    const el = document.querySelector(${JSON.stringify(selector)});
    const item = el.closest('.form-item');
    const hint = item.querySelector('.field-error');
    return {
        invalid: item.classList.contains('is-invalid'),
        aria: el.getAttribute('aria-invalid'),
        hint: hint ? hint.textContent.trim() : null,
        focused: document.activeElement === el
    };
})()`);

suite('字段级校验提示和公共分页', '/__test__/core/pipeline-run-button.html', ({ test }) => {
    test('新建流水线任务只缺分支：分支一项标红、写明原因并聚焦，不发请求', async page => {
        await openCreateModal(page);
        await page.eval(`(async () => { await confirmModal(); return true; })()`);
        assert.deepStrictEqual(await page.eval('window.__writes'), []);
        const state = await fieldState(page, '#pipelineTaskBranchSelect');
        assert.strictEqual(state.invalid, true);
        assert.strictEqual(state.aria, 'true');
        assert.ok(state.hint, '字段下方应有提示文字');
        assert.strictEqual(state.focused, true);
        const env = await fieldState(page, '#createPipelineTaskForm [name="envId"]');
        assert.strictEqual(env.invalid, false, '填了的字段不标红');
    });

    test('补上分支后，红框和提示文字去掉', async page => {
        await openCreateModal(page);
        await page.eval(`(async () => { await confirmModal(); return true; })()`);
        await page.eval(`(() => {
            const sel = document.getElementById('pipelineTaskBranchSelect');
            sel.insertAdjacentHTML('beforeend', '<option value="main">main</option>');
            sel.value = 'main';
            sel.dispatchEvent(new Event('change', { bubbles: true }));
            return true;
        })()`);
        const state = await fieldState(page, '#pipelineTaskBranchSelect');
        assert.deepStrictEqual({ invalid: state.invalid, aria: state.aria, hint: state.hint }, { invalid: false, aria: null, hint: null });
    });

    test('缺环境和分支时只标第一个（环境）并聚焦它', async page => {
        await openCreateModal(page);
        await page.eval(`(() => { document.querySelector('#createPipelineTaskForm [name="envId"]').value = ''; return true; })()`);
        await page.eval(`(async () => { await confirmModal(); return true; })()`);
        const env = await fieldState(page, '#createPipelineTaskForm [name="envId"]');
        assert.strictEqual(env.invalid, true);
        assert.strictEqual(env.focused, true);
    });

    test('公共分页：流水线列表的每页条数下拉和分页栏输出与原来一致', async page => {
        const out = await page.eval(`JSON.stringify([
            renderPageSizeSelect(20, 'window.changePipelineListPageSize').replace(/\\s+/g, ' ').trim(),
            renderPaginationBar(2, 5, 90, 'window.gotoPipelineListPage').replace(/\\s+/g, ' ').trim()
        ])`);
        assert.deepStrictEqual(JSON.parse(out), [PAGE_SIZE_SNAPSHOT, PAGINATION_SNAPSHOT]);
    });
});
