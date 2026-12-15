'use strict';
/**
 * 界面改版第 ③ 批：工作台。
 * - 指标卡值为 0：数字加 is-zero（颜色 --text-4、字重 500），说明文字淡一档；>0 仍按 danger / warn；
 * - 「运行中」为空：卡片收成一行高，标题和空文案同一行，不再被同排「最近失败」拉高；
 * - 「最近失败」：去掉「失败」徽标；时间按 timeMillis 显示相对时间，悬停 title 为完整时间；
 *   第三行红字「失败于「阶段」：原因首行」，只有阶段时「失败于「阶段」」，都没有时不显示；新字段都为 null 时按旧样式。
 * fixture：fixtures/statistics.html（照抄 dashboard.html 的工作台区块，fetch 返回 window.__overview）。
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
    await page.eval(`(document.getElementById('overviewFailureList').innerHTML = '<span data-i18n="common.loading"></span>', window.__overview = ${JSON.stringify(data)}, loadStatistics(), true)`);
    await page.waitFor(`!document.querySelector('#overviewFailureList [data-i18n="common.loading"]')`);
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
    test('运行中为空：卡片不被「最近失败」拉高，标题和空文案在同一行', async page => {
        await load(page, overview({ recentFailures: [1, 2, 3, 4].map(i => failure(i)) }));
        const r = await page.eval(`(() => {
            const running = document.getElementById('overviewRunningList').closest('.card');
            const failures = document.getElementById('overviewFailureList').closest('.card');
            const title = running.querySelector('.card-title').getBoundingClientRect();
            const empty = running.querySelector('.stats-list-empty').getBoundingClientRect();
            return { cls: running.classList.contains('overview-card-inline-empty'), rh: running.getBoundingClientRect().height, fh: failures.getBoundingClientRect().height,
                     sameRow: Math.abs((title.top + title.bottom) / 2 - (empty.top + empty.bottom) / 2) < 6, emptyRight: empty.left > title.right };
        })()`);
        assert.strictEqual(r.cls, true);
        assert.ok(r.rh < 90, '运行中卡片应只有一行高：' + r.rh);
        assert.ok(r.fh > r.rh + 100, `最近失败照常（${r.fh}），运行中不被拉高（${r.rh}）`);
        assert.ok(r.sameRow && r.emptyRight, '标题和空文案应在同一行：' + JSON.stringify(r));
    });

    test('原因很长时单行省略，不把「最近失败」撑宽、不挤压「运行中」（两张卡片仍按 2:1 排列）', async page => {
        const long = 'mvn package 失败：' + '[ERROR] Failed to execute goal org.apache.maven.plugins:maven-compiler-plugin:3.11.0:compile '.repeat(4);
        await load(page, overview({ recentFailures: [failure(1, { failedStage: '后端构建', reason: long, timeMillis: Date.now() - 60000 })] }));
        const r = await page.eval(`(() => {
            const running = document.getElementById('overviewRunningList').closest('.card').getBoundingClientRect();
            const failures = document.getElementById('overviewFailureList').closest('.card').getBoundingClientRect();
            const row = document.getElementById('overviewFailureList').closest('.stats-layout').getBoundingClientRect();
            const time = document.querySelector('#overviewFailureList .stats-list-time').getBoundingClientRect();
            return { rw: running.width, fw: failures.width, fRight: failures.right, rowRight: row.right, timeRight: time.right };
        })()`);
        assert.ok(r.fRight <= r.rowRight + 1, '最近失败不应超出整行：' + JSON.stringify(r));
        assert.ok(Math.abs(r.rw / r.fw - 2) < 0.1, '两张卡片应为 2:1：' + JSON.stringify(r));
        assert.ok(r.timeRight <= r.fRight, '时间应在卡片内：' + JSON.stringify(r));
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

suite('工作台：最近失败', '/__test__/core/statistics.html', ({ test }) => {
    test('相对时间：刚刚 / 3 分钟前 / 2 小时前 / 昨天 14:20 / 更早显示月日', async page => {
        const r = await page.eval(`(() => {
            const now = new Date(2026, 11, 6, 16, 0, 0).getTime();
            const at = (d, h, m) => new Date(2026, 11, d, h, m, 0).getTime();
            return [now - 20 * 1000, now - 3 * 60 * 1000, now - 2 * 3600 * 1000, at(5, 14, 20), at(1, 9, 5), new Date(2025, 11, 31, 8, 0).getTime()]
                .map(ms => formatOverviewRelativeTime(ms, now));
        })()`);
        assert.deepStrictEqual(r, ['刚刚', '3 分钟前', '2 小时前', '昨天 14:20', '12-01 09:05', '2025-12-31 08:00']);
    });

    test('每项：任务名 + 相对时间（title 完整时间）、服务行、红字「失败于「阶段」：原因」；不再有「失败」徽标', async page => {
        const ms = Date.now() - 3 * 60 * 1000;
        await load(page, overview({ recentFailures: [failure(1, { failedStage: '后端构建', reason: 'mvn package 失败', timeMillis: ms })] }));
        const r = await page.eval(`(() => {
            const item = document.querySelector('#overviewFailureList .stats-list-item');
            const time = item.querySelector('.stats-list-time');
            const reason = item.querySelector('.overview-failure-reason');
            return { badge: !!item.querySelector('.stats-status-badge'), time: time.textContent.trim(), timeTitle: time.getAttribute('title'),
                     title: item.querySelector('.stats-list-title').textContent.trim(), meta: item.querySelector('.stats-list-meta').textContent.trim(),
                     reason: reason && reason.textContent.replace(/\\s+/g, ' ').trim(), reasonTitle: reason && reason.getAttribute('title'),
                     reasonColor: reason && getComputedStyle(reason).color, ellipsis: reason && getComputedStyle(reason).textOverflow,
                     dangerText: (() => { ${COLOR} return color('--danger-text'); })() };
        })()`);
        const full = await page.eval(`formatDateTime(${ms})`);
        assert.strictEqual(r.badge, false);
        assert.strictEqual(r.time, '3 分钟前');
        assert.strictEqual(r.timeTitle, full);
        assert.strictEqual(r.title, 'job-1');
        assert.strictEqual(r.meta, 'shop / dev / main');
        assert.strictEqual(r.reason, '失败于「后端构建」：mvn package 失败');
        assert.ok(r.reasonTitle.includes('mvn package 失败'));
        assert.strictEqual(r.reasonColor, r.dangerText);
        assert.strictEqual(r.ellipsis, 'ellipsis');
    });

    test('reason 为 null 只显示「失败于「阶段」」；只有原因时显示原因；都没有时不显示这一行', async page => {
        const ms = Date.now() - 60 * 60 * 1000;
        await load(page, overview({ recentFailures: [
            failure(1, { failedStage: '拉取代码', reason: null, timeMillis: ms }),
            failure(2, { failedStage: null, reason: '任务级错误：找不到节点', timeMillis: ms }),
            failure(3, { failedStage: null, reason: null, timeMillis: ms })
        ] }));
        const r = await page.eval(`Array.from(document.querySelectorAll('#overviewFailureList .stats-list-item')).map(item => {
            const el = item.querySelector('.overview-failure-reason');
            return el ? el.textContent.replace(/\\s+/g, ' ').trim() : null;
        })`);
        assert.deepStrictEqual(r, ['失败于「拉取代码」', '任务级错误：找不到节点', null]);
    });

    test('新字段都为 null（旧接口 / 扩展自定义项）：按旧样式显示徽标和 timeText', async page => {
        await load(page, overview({ recentFailures: [failure(1)] }));
        const r = await page.eval(`(() => {
            const item = document.querySelector('#overviewFailureList .stats-list-item');
            return { badge: !!item.querySelector('.stats-status-badge'), time: item.querySelector('.stats-list-time').textContent.trim(), reason: !!item.querySelector('.overview-failure-reason') };
        })()`);
        assert.deepStrictEqual(r, { badge: true, time: '12-06 10:00', reason: false });
    });

    test('failedStage / reason 按文本显示，含 <script> 不执行', async page => {
        await load(page, overview({ recentFailures: [failure(1, { failedStage: XSS, reason: XSS, timeMillis: Date.now() })] }));
        await page.eval(`new Promise(r => setTimeout(() => r(true), 300))`);
        const r = await page.eval(`(() => {
            const el = document.querySelector('#overviewFailureList .overview-failure-reason');
            return { text: el.textContent, nodes: el.querySelectorAll('img, script').length, xss: window.__xss === undefined ? null : window.__xss };
        })()`);
        assert.ok(r.text.includes(XSS), r.text);
        assert.strictEqual(r.nodes, 0);
        assert.strictEqual(r.xss, null);
        assert.deepStrictEqual(page.errors(), []);
    });
});

suite('工作台：最近失败只显示 3 条', '/__test__/core/statistics.html', ({ test }) => {
    const titles = page => page.eval(`Array.from(document.querySelectorAll('#overviewFailureList .stats-list-item .stats-list-title')).map(el => el.textContent.trim())`);

    test('后端返回 5 条时只渲染前 3 条（新样式）', async page => {
        const now = Date.now();
        await load(page, overview({ recentFailures: [1, 2, 3, 4, 5].map(i => failure(i, { failedStage: '构建', timeMillis: now - i * 60000 })) }));
        assert.deepStrictEqual(await titles(page), ['job-1', 'job-2', 'job-3']);
        assert.deepStrictEqual(page.errors(), []);
    });

    test('旧接口 / 扩展自定义项（无新字段）返回 5 条时同样只渲染 3 条', async page => {
        await load(page, overview({ recentFailures: [1, 2, 3, 4, 5].map(i => failure(i)) }));
        assert.deepStrictEqual(await titles(page), ['job-1', 'job-2', 'job-3']);
    });

    test('不足 3 条全部显示；为空时空状态不变', async page => {
        await load(page, overview({ recentFailures: [1, 2].map(i => failure(i)) }));
        assert.deepStrictEqual(await titles(page), ['job-1', 'job-2']);
        await load(page, overview());
        const empty = await page.eval(`(() => { const el = document.querySelector('#overviewFailureList .stats-list-empty'); return el ? el.textContent.trim() : null; })()`);
        assert.strictEqual(empty, await page.eval(`t('statistics.failures.empty')`));
    });

    test('「运行中」不受影响：返回 5 条全部显示', async page => {
        const running = [1, 2, 3, 4, 5].map(i => ({ type: 'job', id: 10 + i, title: 'run-' + i, meta: 'shop / dev', status: 'BUILDING', timeText: '12-06 10:00', linkSection: 'pipeline' }));
        await load(page, overview({ runningJobs: running }));
        const n = await page.eval(`document.querySelectorAll('#overviewRunningList .stats-list-item').length`);
        assert.strictEqual(n, 5);
    });
});
