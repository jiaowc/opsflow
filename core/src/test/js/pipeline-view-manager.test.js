'use strict';
/**
 * 「视图管理」挪进「工作视图」：
 * - 侧栏不再有「视图管理」；有 pipeline_config:manage 的人在工作视图标题右边看到「管理视图」，其他人看不到（布局见 pipeline-toolbar-layout.test.js）；
 * - 「管理视图」打开列表弹窗（通用弹窗，800 宽），新建、编辑沿用原来的表单：表单替换列表弹窗，保存或取消后回到刷新过的列表；
 *   删除、关掉弹窗后页签马上刷新，当前选中的视图被删了退回第一个视图；
 * - 旧地址 /pipeline-views、旧书签 /pipeline-config#pipeline-view 跳到 /pipeline 并自动打开弹窗，没权限的只跳不弹；
 * - 一个视图都没有时，有权限的人在页签栏看到「还没有视图」和「新建视图」。
 * fixture：fixtures/menu-nav.html（真实的 dashboard.html 结构、routes.js、core.js、pipeline.js 等）。
 */
const assert = require('node:assert');
const path = require('path');
const { suite } = require(path.join(__dirname, '..', '..', '..', '..', 'scripts', 'dev', 'frontend-test', 'suite'));

const VIEWS = [
    { id: 1, name: 'dev', envId: 11, envName: 'dev', roleNames: ['开发'], roleIds: [2], description: '开发环境' },
    { id: 2, name: 'prod', envId: 12, envName: 'prod', roleNames: [], roleIds: [], description: '' }
];

/** 假后端：视图增删改查在 window.__views 上；流水线任务列表一直挂起（这里只看页签和弹窗） */
async function setUp(page, opts) {
    const o = Object.assign({ views: VIEWS, permissions: ['*'], selected: null }, opts || {});
    await page.eval(`(() => {
        currentUser = { authenticated: true, username: 'u', permissions: ${JSON.stringify(o.permissions)} };
        window.__views = ${JSON.stringify(o.views)};
        window.__writes = [];
        window.__confirms = [];
        window.confirmDialog = async message => { window.__confirms.push(String(message)); return true; };
        try {
            ${o.selected == null ? `localStorage.removeItem('opsflow_pipeline_view_id')` : `localStorage.setItem('opsflow_pipeline_view_id', ${JSON.stringify(String(o.selected))})`};
        } catch (e) { /* 无痕模式等 */ }
        const json = body => Promise.resolve(new Response(JSON.stringify(body), { headers: { 'Content-Type': 'application/json' } }));
        window.fetch = (url, init) => {
            const u = String(url);
            const method = (init && init.method) || 'GET';
            const body = init && init.body ? JSON.parse(init.body) : null;
            if (method !== 'GET') window.__writes.push(method + ' ' + u);
            if (u === '/api/pipeline-view/list') return json(window.__views);
            if (u === '/api/env/list') return json([{ id: 11, name: 'dev' }, { id: 12, name: 'prod' }, { id: 13, name: 'test' }]);
            if (u === '/api/role/list') return json([{ id: 2, name: '开发' }]);
            if (u === '/api/pipeline-view/create') {
                const created = Object.assign({ id: 9, envName: 'test', roleNames: [] }, body);
                window.__views = window.__views.concat([created]);
                return json(created);
            }
            const m = /^\\/api\\/pipeline-view\\/(\\d+)$/.exec(u);
            if (m && method === 'GET') return json(window.__views.find(v => String(v.id) === m[1]));
            if (m && method === 'PUT') {
                window.__views = window.__views.map(v => String(v.id) === m[1] ? Object.assign({}, v, body) : v);
                return json({ success: true });
            }
            if (m && method === 'DELETE') {
                window.__views = window.__views.filter(v => String(v.id) !== m[1]);
                return json({ success: true });
            }
            return new Promise(() => {});
        };
        applyPermissionUI();
        return true;
    })()`);
}

const wait = (page, cond) => page.eval(`(async () => {
    for (let i = 0; i < 100; i++) {
        if (${cond}) return true;
        await new Promise(r => setTimeout(r, 20));
    }
    return false;
})()`);
const settle = page => page.eval(`new Promise(r => setTimeout(() => r(true), 80))`);

/** 进入工作视图（不等任务列表，它一直挂起） */
async function enterPipeline(page, url) {
    await page.eval(`(() => {
        history.replaceState(null, '', ${JSON.stringify(url || '/pipeline')});
        initSectionFromUrl();
        return true;
    })()`);
    await settle(page);
}

const tabs = page => page.eval(`(() => {
    const box = document.getElementById('pipelineViewTabs');
    const btn = document.getElementById('pipelineViewManageBtn');
    return {
        names: Array.from(box.querySelectorAll('.pipeline-view-tab[data-view-id] > span:last-child')).map(b => b.textContent.trim()),
        active: (box.querySelector('.pipeline-view-tab.active > span:last-child') || { textContent: '' }).textContent.trim(),
        manage: btn && btn.offsetParent !== null ? btn.textContent.trim() : null,
        manageInHeader: !!btn && !!btn.closest('#pipeline-section .section-header'),
        empty: (box.querySelector('.pipeline-view-empty') || { textContent: '' }).textContent.replace(/\\s+/g, ' ').trim()
    };
})()`);
const modal = page => page.eval(`(() => {
    const m = document.querySelector('#modalContainer .modal');
    if (!m) return null;
    return {
        title: m.querySelector('.modal-header h3').textContent.trim(),
        className: m.className,
        rows: Array.from(m.querySelectorAll('#pipelineViewList tr')).map(tr => Array.from(tr.cells).map(td => td.textContent.replace(/\\s+/g, ' ').trim())),
        heads: Array.from(m.querySelectorAll('thead th')).map(th => th.textContent.trim()),
        form: (m.querySelector('form') || {}).id || null
    };
})()`);
const openManager = async page => {
    await page.eval(`(document.getElementById('pipelineViewManageBtn').click(), true)`);
    await wait(page, `document.querySelectorAll('#modalContainer #pipelineViewList tr td').length > 1`);
};

suite('工作视图：管理视图', '/__test__/core/menu-nav.html', ({ test }) => {
    test('侧栏和路由表里没有「视图管理」，也没有它的页面区块', async page => {
        const state = await page.eval(`({
            menu: !!document.querySelector('.menu-item[data-section="pipeline-views"]'),
            section: !!document.getElementById('pipeline-views-section'),
            route: OPSFLOW_CORE_ROUTES.some(r => r.section === 'pipeline-views'),
            text: Array.from(document.querySelectorAll('.sidebar .menu-item')).map(a => a.textContent.trim()).includes('视图管理')
        })`);
        assert.deepStrictEqual(state, { menu: false, section: false, route: false, text: false });
    });

    test('有 pipeline_config:manage：标题右边是「管理视图」；没有的人看不到', async page => {
        await setUp(page);
        await enterPipeline(page);
        let state = await tabs(page);
        assert.deepStrictEqual(state.names, ['dev', 'prod']);
        assert.strictEqual(state.manage, '管理视图');
        assert.strictEqual(state.manageInHeader, true);
        assert.strictEqual(await page.eval(`!!document.querySelector('#pipelineViewManageBtn svg')`), true);

        await setUp(page, { permissions: ['pipeline:view'] });
        await enterPipeline(page);
        state = await tabs(page);
        assert.deepStrictEqual(state.names, ['dev', 'prod']);
        assert.strictEqual(state.manage, null);
    });

    test('弹窗：800 宽通用弹窗，列出视图；长的角色和描述换行，不出横向滚动', async page => {
        const long = '这是一段很长的描述，'.repeat(20);
        await setUp(page, { views: [Object.assign({}, VIEWS[0], { description: long, roleNames: Array.from({ length: 12 }, (_, i) => '角色' + i) }), VIEWS[1]] });
        await enterPipeline(page);
        await openManager(page);
        const m = await modal(page);
        assert.strictEqual(m.title, '管理视图');
        assert.strictEqual(m.className, 'modal');
        assert.deepStrictEqual(m.heads, ['视图名称', '关联环境', '可见角色', '描述', '操作']);
        assert.deepStrictEqual(m.rows.map(r => r[0]), ['dev', 'prod']);
        assert.strictEqual(m.rows[1][2], '仅管理员可见');
        const overflow = await page.eval(`(() => {
            const box = document.querySelector('#modalContainer .table-container');
            return { scroll: box.scrollWidth, client: box.clientWidth, width: document.querySelector('#modalContainer .modal').getBoundingClientRect().width };
        })()`);
        assert.ok(overflow.scroll <= overflow.client, JSON.stringify(overflow));
        assert.strictEqual(Math.round(overflow.width), 800);
    });

    test('新建：表单替换列表弹窗，保存后回到刷新过的列表，页签也多了新视图', async page => {
        await setUp(page);
        await enterPipeline(page);
        await openManager(page);
        await page.eval(`(document.querySelector('#modalContainer #addPipelineViewBtn').click(), true)`);
        await wait(page, `!!document.getElementById('createPipelineViewForm')`);
        await page.eval(`(() => {
            const f = document.getElementById('createPipelineViewForm');
            f.querySelector('[name="name"]').value = 'test';
            f.querySelector('[name="envId"]').value = '13';
            return true;
        })()`);
        await page.eval(`(async () => { await confirmModal(); return true; })()`);
        await wait(page, `document.querySelectorAll('#modalContainer #pipelineViewList tr').length === 3`);
        const m = await modal(page);
        assert.strictEqual(m.title, '管理视图');
        assert.deepStrictEqual(m.rows.map(r => r[0]), ['dev', 'prod', 'test']);
        assert.deepStrictEqual((await tabs(page)).names, ['dev', 'prod', 'test']);
    });

    test('编辑：取消表单回到列表；保存后列表和页签都是新名字', async page => {
        await setUp(page);
        await enterPipeline(page);
        await openManager(page);
        await page.eval(`(document.querySelector('#modalContainer #pipelineViewList .btn-edit').click(), true)`);
        await wait(page, `!!document.getElementById('editPipelineViewForm')`);
        await page.eval(`(closeModal(), true)`);
        await wait(page, `document.querySelectorAll('#modalContainer #pipelineViewList tr td').length > 1`);
        assert.strictEqual((await modal(page)).title, '管理视图');

        await page.eval(`(document.querySelector('#modalContainer #pipelineViewList .btn-edit').click(), true)`);
        await wait(page, `!!document.getElementById('editPipelineViewForm')`);
        await page.eval(`(document.querySelector('#editPipelineViewForm [name="name"]').value = 'dev-2', true)`);
        await page.eval(`(async () => { await confirmModal(); return true; })()`);
        await wait(page, `(document.querySelector('#modalContainer #pipelineViewList td') || {}).textContent === 'dev-2'`);
        assert.deepStrictEqual((await modal(page)).rows.map(r => r[0]), ['dev-2', 'prod']);
        assert.deepStrictEqual((await tabs(page)).names, ['dev-2', 'prod']);
    });

    test('删除当前选中的视图：列表和页签马上刷新，选中退回第一个视图', async page => {
        await setUp(page, { selected: 2 });
        await enterPipeline(page);
        assert.strictEqual((await tabs(page)).active, 'prod');
        await openManager(page);
        await page.eval(`(() => {
            const row = Array.from(document.querySelectorAll('#modalContainer #pipelineViewList tr')).find(tr => tr.cells[0].textContent.trim() === 'prod');
            deletePipelineView(2);
            return !!row;
        })()`);
        await wait(page, `document.querySelectorAll('#modalContainer #pipelineViewList tr').length === 1`);
        assert.deepStrictEqual(await page.eval('window.__writes'), ['DELETE /api/pipeline-view/2']);
        const state = await tabs(page);
        assert.deepStrictEqual(state.names, ['dev']);
        assert.strictEqual(state.active, 'dev');
        assert.ok(await modal(page), '删除后弹窗留着');
    });

    test('关掉弹窗后页签按最新的视图列表刷新，不整页重载', async page => {
        await setUp(page);
        await enterPipeline(page);
        await openManager(page);
        await page.eval(`(window.__marker = 1, window.__views = window.__views.concat([{ id: 5, name: 'uat', envId: 13, envName: 'test', roleNames: [] }]), closeModal(), true)`);
        await wait(page, `document.querySelectorAll('#pipelineViewTabs .pipeline-view-tab[data-view-id]').length === 3`);
        assert.strictEqual(await modal(page), null);
        assert.deepStrictEqual((await tabs(page)).names, ['dev', 'prod', 'uat']);
        assert.strictEqual(await page.eval('window.__marker'), 1);
    });

    for (const url of ['/pipeline-views', '/pipeline-config#pipeline-view']) {
        test(`旧地址 ${url}：跳到 /pipeline 并打开管理视图弹窗`, async page => {
            await setUp(page);
            await enterPipeline(page, url);
            await wait(page, `!!document.querySelector('#modalContainer #pipelineViewList td')`);
            const state = await page.eval(`({ active: document.querySelector('.content-section.active').id, path: location.pathname, hash: location.hash, title: document.title })`);
            assert.deepStrictEqual(state, { active: 'pipeline-section', path: '/pipeline', hash: '', title: '工作视图 - OpsFlow' });
            assert.strictEqual((await modal(page)).title, '管理视图');
        });

        test(`旧地址 ${url}：没有 pipeline_config:manage 只跳到工作视图，不弹窗`, async page => {
            await setUp(page, { permissions: ['pipeline:view'] });
            await enterPipeline(page, url);
            const state = await page.eval(`({ active: document.querySelector('.content-section.active').id, path: location.pathname })`);
            assert.deepStrictEqual(state, { active: 'pipeline-section', path: '/pipeline' });
            assert.strictEqual(await modal(page), null);
        });
    }

    test('站内链接到旧地址：同样到工作视图并打开弹窗，地址栏不带页签', async page => {
        await setUp(page);
        await enterPipeline(page, '/statistics');
        await page.eval(`(navigateToHref('/pipeline-views'), true)`);
        await wait(page, `!!document.querySelector('#modalContainer #pipelineViewList td')`);
        assert.deepStrictEqual(await page.eval(`({ path: location.pathname, hash: location.hash })`), { path: '/pipeline', hash: '' });
    });

    test('停在 CI/CD 配置时把地址栏改成 #pipeline-view：同样到工作视图并打开弹窗', async page => {
        await setUp(page);
        await page.eval(`(async () => {
            bindMenuNavigation();
            history.replaceState(null, '', '/pipeline-config');
            initSectionFromUrl();
            location.hash = 'pipeline-view';
            await new Promise(r => window.addEventListener('hashchange', () => setTimeout(r, 0), { once: true }));
            return true;
        })()`);
        await wait(page, `!!document.querySelector('#modalContainer #pipelineViewList td')`);
        assert.deepStrictEqual(await page.eval(`({ active: document.querySelector('.content-section.active').id, path: location.pathname, hash: location.hash })`),
            { active: 'pipeline-section', path: '/pipeline', hash: '' });
    });

    test('一个视图都没有：有权限的人页签栏写「还没有视图」，旁边能新建；没权限的照旧', async page => {
        await setUp(page, { views: [] });
        await enterPipeline(page);
        let state = await tabs(page);
        assert.deepStrictEqual(state.names, []);
        assert.strictEqual(state.empty, '还没有视图 新建视图');
        assert.strictEqual(state.manage, '管理视图');
        assert.strictEqual(await page.eval(`(() => {
            let hit = false;
            window.showCreatePipelineViewModal = () => { hit = true; };
            document.querySelector('#pipelineViewTabs .pipeline-view-empty button').click();
            return hit;
        })()`), true);

        await setUp(page, { views: [], permissions: ['pipeline:view'] });
        await enterPipeline(page);
        state = await tabs(page);
        assert.strictEqual(state.empty, '');
        assert.strictEqual(state.manage, null);
        assert.match(await page.eval(`document.getElementById('pipelineViewTabs').textContent`), /暂无可访问的工作视图/);
    });

    test('英文文案', async page => {
        await setUp(page, { views: [] });
        await page.eval(`(setLocale('en'), true)`);
        try {
            await enterPipeline(page);
            const state = await tabs(page);
            assert.strictEqual(state.manage, 'Manage views');
            assert.strictEqual(state.empty, 'No views yet New view');
        } finally {
            await page.eval(`(setLocale('zh'), true)`);
        }
    });
});
