'use strict';
/**
 * 界面改版第 ③ 批：工作台。
 * - 指标卡值为 0：数字加 is-zero（颜色 --text-4、字重 500），说明文字淡一档；>0 仍按 danger / warn；
 * - 「运行中」为空：卡片收成一行高，标题和空文案同一行；
 * - 工作台不再显示「最近失败」（2026-12-18 去掉）：接口照常返回 recentFailures 也不显示，「运行中」独占第三排、占满整行。
 * fixture：fixtures/statistics.html（取真实 dashboard.html 的工作台区块，fetch 返回 window.__overview）。
 */
const assert = require('node:assert');
const path = require('path');
const { suite } = require(path.join(__dirname, '..', '..', '..', '..', 'scripts', 'dev', 'frontend-test', 'suite'));

const XSS = '<img src="x" onerror="window.__xss = 1"><script>window.__xss = 2</script>';

function failure(id, extra) {
    return Object.assign({ type: 'job', id, title: 'job-' + id, meta: 'shop / dev / main', status: 'FAILED', timeText: '12-06 10:00', linkSection: 'pipeline' }, extra || {});
}

function overview(over) {
    return Object.assign({
        action: { pendingApprovals: null, runningJobs: 0, todayBuilds: 3, todaySuccess: 3, todayFailed: 0, todaySuccessRate: 100, offlineNodes: 2, totalNodes: 3 },
        buildTrend: [], deployFunnel: null, runningJobs: [], recentFailures: [], views: []
    }, over || {});
}

async function load(page, data) {
    // 先放回「加载中」，等它被替换掉，连续加载两次时也能等到第二次渲染完
    await page.eval(`(document.getElementById('overviewRunningList').innerHTML = '<span data-i18n="common.loading"></span>', window.__overview = ${JSON.stringify(data)}, loadStatistics(), true)`);
    await page.waitFor(`!document.querySelector('#overviewRunningList [data-i18n="common.loading"]')`);
}

const COLOR = `
    const probe = document.createElement('span');
    document.body.appendChild(probe);
    const color = v => { probe.style.color = ''; probe.style.color = getComputedStyle(document.documentElement).getPropertyValue(v).trim(); return getComputedStyle(probe).color; };
`;

suite('工作台：指标卡 0 值弱化', '/__test__/core/statistics.html', ({ test }) => {
    test('值为 0 的指标有 is-zero、数字 --text-4 字重 500、说明文字更淡；>0 的不变', async page => {
        await load(page, overview());
        const r = await page.eval(`(() => {
            ${COLOR}
            const v = id => { const el = document.getElementById(id); const cs = getComputedStyle(el); return { zero: el.classList.contains('is-zero'), color: cs.color, weight: cs.fontWeight }; };
            const hintColor = id => getComputedStyle(document.querySelector('#' + id + ' .overview-kpi-hint')).opacity;
            return {
                running: v('statRunningJobs'), failed: v('statTodayFailed'), offline: v('statOfflineNodes'),
                text4: color('--text-4'), danger: color('--danger'),
                runningHint: hintColor('kpiRunningJobs'), offlineHint: hintColor('kpiOfflineNodes'),
                failedDanger: document.getElementById('statTodayFailed').classList.contains('overview-kpi-danger'),
                offlineDanger: document.getElementById('statOfflineNodes').classList.contains('overview-kpi-danger')
            };
        })()`);
        assert.deepStrictEqual(r.running, { zero: true, color: r.text4, weight: '500' });
        assert.deepStrictEqual(r.failed, { zero: true, color: r.text4, weight: '500' });
        assert.strictEqual(r.failedDanger, false);
        assert.deepStrictEqual(r.offline.zero, false);
        assert.strictEqual(r.offline.color, r.danger);
        assert.strictEqual(r.offlineDanger, true);
        assert.ok(Number(r.runningHint) < Number(r.offlineHint), `0 值卡片的说明文字应更淡：${r.runningHint} vs ${r.offlineHint}`);
    });

    test('值从 0 变为 >0 时去掉 is-zero（刷新后状态正确）', async page => {
        await load(page, overview());
        await load(page, overview({ action: { runningJobs: 2, todayFailed: 1, offlineNodes: 0, totalNodes: 3, todayBuilds: 3 } }));
        const r = await page.eval(`['statRunningJobs', 'statTodayFailed', 'statOfflineNodes'].map(id => document.getElementById(id).classList.contains('is-zero'))`);
        assert.deepStrictEqual(r, [false, false, true]);
    });
});

suite('工作台：运行中为空时收成一行', '/__test__/core/statistics.html', ({ test }) => {
    test('运行中为空：卡片收成一行高，标题和空文案在同一行（接口返回了 recentFailures 也一样）', async page => {
        await load(page, overview({ recentFailures: [1, 2, 3, 4].map(i => failure(i)) }));
        const r = await page.eval(`(() => {
            const running = document.getElementById('overviewRunningList').closest('.card');
            const title = running.querySelector('.card-title').getBoundingClientRect();
            const empty = running.querySelector('.stats-list-empty').getBoundingClientRect();
            return { cls: running.classList.contains('overview-card-inline-empty'), rh: running.getBoundingClientRect().height,
                     sameRow: Math.abs((title.top + title.bottom) / 2 - (empty.top + empty.bottom) / 2) < 6, emptyRight: empty.left > title.right };
        })()`);
        assert.strictEqual(r.cls, true);
        assert.ok(r.rh < 90, '运行中卡片应只有一行高：' + r.rh);
        assert.ok(r.sameRow && r.emptyRight, '标题和空文案应在同一行：' + JSON.stringify(r));
    });

    test('运行中的项带了 timeMillis 也保持原样（有「构建中」徽标、timeText，没有失败原因行）', async page => {
        await load(page, overview({ runningJobs: [failure(9, { status: 'BUILDING', timeText: '12-06 12:59', timeMillis: Date.now() - 30000 })] }));
        const r = await page.eval(`(() => {
            const item = document.querySelector('#overviewRunningList .stats-list-item');
            return { badge: (item.querySelector('.stats-status-badge') || {}).textContent, time: item.querySelector('.stats-list-time').textContent.trim(), reason: !!item.querySelector('.overview-failure-reason') };
        })()`);
        assert.deepStrictEqual(r, { badge: await page.eval(`formatBuildStatus('BUILDING')`), time: '12-06 12:59', reason: false });
    });

    test('运行中不为空：恢复正常卡片', async page => {
        await load(page, overview({ runningJobs: [failure(9, { status: 'BUILDING' })] }));
        const cls = await page.eval(`document.getElementById('overviewRunningList').closest('.card').classList.contains('overview-card-inline-empty')`);
        assert.strictEqual(cls, false);
    });
});

suite('工作台：不再显示「最近失败」', '/__test__/core/statistics.html', ({ test }) => {
    const row = `(() => {
        const running = document.getElementById('overviewRunningList').closest('.card');
        const layout = running.closest('.stats-layout');
        const w = el => Math.round(el.getBoundingClientRect().width);
        return { cards: layout.querySelectorAll(':scope > .card').length, single: layout.classList.contains('overview-secondary-single'),
                 runningWidth: w(running), rowWidth: w(layout) };
    })()`;

    test('接口返回了 recentFailures 也没有「最近失败」卡片', async page => {
        await load(page, overview({ recentFailures: [1, 2, 3].map(i => failure(i, { failedStage: '后端构建', reason: 'mvn package 失败', timeMillis: Date.now() })) }));
        const r = await page.eval(`(() => {
            const sec = document.getElementById('statistics-section');
            return { list: !!document.getElementById('overviewFailureList'), key: !!sec.querySelector('[data-i18n="statistics.card.recentFailures"]'),
                     items: sec.querySelectorAll('.overview-failure-item').length, text: sec.innerText.includes('最近失败') || sec.innerText.includes('mvn package') };
        })()`);
        assert.deepStrictEqual(r, { list: false, key: false, items: 0, text: false });
        assert.deepStrictEqual(page.errors(), []);
    });

    test('第三排只剩「运行中」，占满整行（为空和不为空都一样）', async page => {
        await load(page, overview());
        let r = await page.eval(row);
        assert.strictEqual(r.cards, 1, JSON.stringify(r));
        assert.strictEqual(r.single, true, JSON.stringify(r));
        assert.ok(Math.abs(r.runningWidth - r.rowWidth) <= 1, '运行中应占满整行：' + JSON.stringify(r));
        const running = [1, 2, 3, 4, 5].map(i => ({ type: 'job', id: 10 + i, title: 'run-' + i, meta: 'shop / dev', status: 'BUILDING', timeText: '12-06 10:00', linkSection: 'pipeline' }));
        await load(page, overview({ runningJobs: running }));
        r = await page.eval(row);
        assert.ok(Math.abs(r.runningWidth - r.rowWidth) <= 1, '运行中应占满整行：' + JSON.stringify(r));
        assert.strictEqual(await page.eval(`document.querySelectorAll('#overviewRunningList .stats-list-item').length`), 5);
    });

    test('加载失败：运行中显示加载失败，不报错', async page => {
        await page.eval(`(window.fetch = () => Promise.resolve({ ok: false, statusText: 'boom', text: () => Promise.resolve('boom') }), true)`);
        await page.eval(`(async () => { await loadStatistics(); return true; })()`);
        assert.strictEqual(await page.eval(`document.getElementById('overviewRunningList').textContent.trim()`), await page.eval(`t('statistics.loadFailed')`));
    });
});
