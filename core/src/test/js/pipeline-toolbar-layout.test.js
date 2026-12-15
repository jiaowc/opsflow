'use strict';
/**
 * 工作视图列表页的按钮布局：
 *   工作视图                                           [⚙ 管理视图]
 *   [dev] [test] [全部] …          [刷新]  搜索 [________]  [新建任务]
 * - 标题右边只放「管理视图」（白底次要按钮），只有 pipeline_config:manage 看得到，页签栏里不再有它；
 * - 页签行右侧依次是刷新、搜索、新建任务，「新建任务」是全页唯一的蓝色主按钮；页签很多时页签换行，这一组不换行、不被挤掉；
 * - 任务详情页：页签行隐藏，标题右边只有详情页的刷新。
 * fixture：fixtures/menu-nav.html（真实的 dashboard.html 结构、routes.js、core.js、pipeline.js 等）。
 */
const assert = require('node:assert');
const path = require('path');
const { suite } = require(path.join(__dirname, '..', '..', '..', '..', 'scripts', 'dev', 'frontend-test', 'suite'));

const views = n => Array.from({ length: n }, (_, i) => ({ id: i + 1, name: 'view-' + (i + 1), envId: i + 1, envName: 'env' + (i + 1), roleNames: [] }));

/** 进入工作视图列表（任务列表请求一直挂起，这里只看按钮） */
async function enterList(page, opts) {
    const o = Object.assign({ permissions: ['*'], views: views(3) }, opts || {});
    await page.eval(`(async () => {
        currentUser = { authenticated: true, username: 'u', permissions: ${JSON.stringify(o.permissions)} };
        const list = ${JSON.stringify(o.views)};
        window.fetch = url => String(url) === '/api/pipeline-view/list'
            ? Promise.resolve(new Response(JSON.stringify(list)))
            : new Promise(() => {});
        applyPermissionUI();
        history.replaceState(null, '', '/pipeline');
        initSectionFromUrl();
        await new Promise(r => setTimeout(r, 100));
        return true;
    })()`);
}

/** 看得见的按钮（id、文字、是不是主按钮），按页面上的顺序 */
const visibleIn = (page, selector) => page.eval(`Array.from(document.querySelectorAll(${JSON.stringify(selector)}))
    .filter(el => el.offsetParent !== null)
    .map(el => ({ id: el.id, text: el.textContent.replace(/\\s+/g, ' ').trim(), primary: el.classList.contains('btn-primary') }))`);

suite('工作视图：列表页按钮布局', '/__test__/core/menu-nav.html', ({ test }) => {
    test('标题右边只有「管理视图」，白底次要按钮；页签栏里没有它', async page => {
        await enterList(page);
        assert.deepStrictEqual(await visibleIn(page, '#pipeline-section .section-header .section-actions button'),
            [{ id: 'pipelineViewManageBtn', text: '管理视图', primary: false }]);
        assert.strictEqual(await page.eval(`document.getElementById('pipelineViewManageBtn').classList.contains('btn-secondary')`), true);
        assert.strictEqual(await page.eval(`!!document.querySelector('#pipelineViewManageBtn svg')`), true);
        assert.strictEqual(await page.eval(`!!document.querySelector('#pipelineViewTabs #pipelineViewManageBtn, #pipelineViewTabs .pipeline-view-manage')`), false);
    });

    test('没有 pipeline_config:manage：标题右边没有按钮，也不占位', async page => {
        await enterList(page, { permissions: ['pipeline:view', 'pipeline:run'] });
        assert.deepStrictEqual(await visibleIn(page, '#pipeline-section .section-header .section-actions button'), []);
        assert.strictEqual(await page.eval(`document.querySelector('#pipeline-section .section-header .section-actions').getBoundingClientRect().width`), 0);
    });

    test('页签行右侧依次是刷新、搜索、新建任务，新建任务是全页唯一的主按钮', async page => {
        await enterList(page);
        const order = await page.eval(`Array.from(document.querySelectorAll('#pipelineListToolbar .pipeline-list-actions > *'))
            .map(el => el.id || el.querySelector('input').id)`);
        assert.deepStrictEqual(order, ['pipelineHeaderRefreshBtn', 'pipelineSearchInput', 'pipelineCreateBtn']);
        const primary = await page.eval(`Array.from(document.querySelectorAll('#pipeline-section .btn-primary')).filter(el => el.offsetParent !== null).map(el => el.id)`);
        assert.deepStrictEqual(primary, ['pipelineCreateBtn']);
        assert.strictEqual(await page.eval(`document.getElementById('pipelineCreateBtn').textContent.trim()`), '新建任务');
    });

    test('没有 pipeline:run 看不到「新建任务」，刷新和搜索还在', async page => {
        await enterList(page, { permissions: ['pipeline:view'] });
        assert.deepStrictEqual((await visibleIn(page, '#pipelineListToolbar .pipeline-list-actions button')).map(b => b.id), ['pipelineHeaderRefreshBtn']);
        assert.strictEqual(await page.eval(`document.getElementById('pipelineSearchInput').offsetParent !== null`), true);
    });

    test('搜索框 180px，占位文字中英文都放得下', async page => {
        await enterList(page);
        for (const locale of ['zh', 'en']) {
            const r = await page.eval(`(() => {
                setLocale(${JSON.stringify(locale)});
                applyI18n(document);
                const input = document.getElementById('pipelineSearchInput');
                const style = getComputedStyle(input);
                const ctx = document.createElement('canvas').getContext('2d');
                ctx.font = style.fontSize + ' ' + style.fontFamily;
                // 可用宽度 = 外框宽度减去边框和内边距（Chrome 里 input 的 clientWidth 已扣掉内边距，不能再减一次）
                const px = k => parseFloat(style[k]);
                const room = input.offsetWidth - px('borderLeftWidth') - px('borderRightWidth') - px('paddingLeft') - px('paddingRight');
                return { width: input.getBoundingClientRect().width, text: ctx.measureText(input.placeholder).width, room, placeholder: input.placeholder };
            })()`);
            assert.strictEqual(Math.round(r.width), 180, locale);
            assert.strictEqual(r.placeholder, locale === 'zh' ? '服务、分支、用户…' : 'Service, branch, user…');
            assert.ok(r.text <= r.room, `${locale} 占位文字会被截断：${JSON.stringify(r)}`);
        }
        await page.eval(`(setLocale('zh'), true)`);
    });

    test('只改工作视图的搜索框：服务管理等页面的公共搜索框仍是 240px', async page => {
        await enterList(page);
        const widths = await page.eval(`(() => {
            const w = id => getComputedStyle(document.getElementById(id)).width;
            return { pipeline: w('pipelineSearchInput'), services: w('serviceSearchInput') };
        })()`);
        assert.deepStrictEqual(widths, { pipeline: '180px', services: '240px' });
    });

    test('页签很多：页签换行，右侧这一组在一行里、贴着右边、不被挤掉', async page => {
        await enterList(page, { views: views(30) });
        const r = await page.eval(`(() => {
            const bar = document.getElementById('pipelineListToolbar').getBoundingClientRect();
            const tabs = document.getElementById('pipelineViewTabs').getBoundingClientRect();
            const group = document.querySelector('#pipelineListToolbar .pipeline-list-actions');
            const g = group.getBoundingClientRect();
            const tops = Array.from(group.children).filter(el => el.offsetParent !== null).map(el => Math.round(el.getBoundingClientRect().top + el.getBoundingClientRect().height / 2));
            return { barRight: bar.right, groupRight: g.right, groupLeft: g.left, tabsRight: tabs.right, tabsHeight: tabs.height, groupHeight: g.height, tops };
        })()`);
        assert.ok(r.tabsHeight > r.groupHeight * 2, '页签应换成多行：' + JSON.stringify(r));
        assert.ok(Math.abs(r.groupRight - r.barRight) <= 1, '这一组应贴着右边：' + JSON.stringify(r));
        assert.ok(r.tabsRight <= r.groupLeft, '页签不能压到按钮上：' + JSON.stringify(r));
        assert.ok(Math.max(...r.tops) - Math.min(...r.tops) <= 2, '刷新、搜索、新建任务应在同一行：' + JSON.stringify(r));
    });

    test('任务详情页：页签行隐藏，标题右边只有详情刷新；回到列表恢复', async page => {
        await enterList(page);
        await page.eval(`(setPipelineSectionMode('detail'), true)`);
        assert.deepStrictEqual((await visibleIn(page, '#pipeline-section .section-header .section-actions button')).map(b => b.id), ['pipelineDetailRefreshBtn']);
        assert.strictEqual(await page.eval(`document.getElementById('pipelineListToolbar').offsetParent`), null);

        await page.eval(`(setPipelineSectionMode('list'), renderPipelineViewTabs(), true)`);
        assert.deepStrictEqual((await visibleIn(page, '#pipeline-section .section-header .section-actions button')).map(b => b.id), ['pipelineViewManageBtn']);
        assert.deepStrictEqual((await visibleIn(page, '#pipelineListToolbar .pipeline-list-actions button')).map(b => b.id), ['pipelineHeaderRefreshBtn', 'pipelineCreateBtn']);
    });

    test('详情页里权限重新应用（如切换语言）也不会冒出「管理视图」', async page => {
        await enterList(page);
        await page.eval(`(setPipelineSectionMode('detail'), applyPermissionUI(), true)`);
        assert.deepStrictEqual((await visibleIn(page, '#pipeline-section .section-header .section-actions button')).map(b => b.id), ['pipelineDetailRefreshBtn']);
    });

    test('没有视图：页签栏里「还没有视图 / 新建视图」照旧，「管理视图」在标题右边', async page => {
        await enterList(page, { views: [] });
        assert.strictEqual(await page.eval(`document.querySelector('#pipelineViewTabs .pipeline-view-empty').textContent.replace(/\\s+/g, ' ').trim()`), '还没有视图 新建视图');
        assert.deepStrictEqual((await visibleIn(page, '#pipeline-section .section-header .section-actions button')).map(b => b.id), ['pipelineViewManageBtn']);
    });
});
