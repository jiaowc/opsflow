'use strict';
/**
 * 工作台布局（statistics.js + style.css）：社区版没有「我的待审批」和「发布漏斗」时不留空位，企业版布局不变。
 * fixture：fixtures/statistics.html（照抄 dashboard.html 的工作台区块，fetch 返回用例给的数据）。
 * 浏览器窗口 1280 宽，在 1100px 媒体查询之上，即桌面布局。
 */
const assert = require('node:assert');
const path = require('path');
const { suite } = require(path.join(__dirname, '..', '..', '..', '..', 'scripts', 'dev', 'frontend-test', 'suite'));

function overview(edition) {
    const ee = edition === 'ee';
    return {
        action: {
            pendingApprovals: ee ? 3 : null,
            runningJobs: 1, todayBuilds: 9, todaySuccess: 7, todayFailed: 2, todaySuccessRate: 77.8,
            offlineNodes: 0, totalNodes: 3
        },
        buildTrend: ['11-26', '11-27', '11-28', '11-29', '11-30', '12-01', '12-02']
            .map((date, i) => ({ date, success: i, failed: i % 2, total: i + (i % 2) })),
        deployFunnel: ee ? { pendingApproval: 1, approvedPending: 2, deploying: 0, success: 5, failed: 1 } : null,
        runningJobs: [],
        recentFailures: [],
        views: []
    };
}

/** 用给定数据加载工作台，返回各块的宽度（px，保留一位小数） */
async function loadAndMeasure(page, edition) {
    await page.eval(`(window.__overview = ${JSON.stringify(overview(edition))}, loadStatistics(), true)`);
    await page.waitFor(`!!document.querySelector('#overviewBuildTrend .overview-trend-bars')`);
    return page.eval(`(() => {
        const w = el => Math.round(el.getBoundingClientRect().width * 10) / 10;
        const shown = el => getComputedStyle(el).display !== 'none';
        const grid = document.getElementById('overviewActionGrid');
        const gap = parseFloat(getComputedStyle(grid).columnGap) || 0;
        const kpis = Array.from(grid.children).filter(shown);
        const row = document.getElementById('overviewDeployFunnelCard').parentElement;
        const funnel = document.getElementById('overviewDeployFunnelCard');
        return {
            gridWidth: w(grid),
            kpiWidths: kpis.map(w),
            kpiTops: kpis.map(el => Math.round(el.getBoundingClientRect().top)),
            kpiSpan: Math.round((kpis[kpis.length - 1].getBoundingClientRect().right - kpis[0].getBoundingClientRect().left) * 10) / 10,
            gap,
            rowWidth: w(row),
            trendWidth: w(row.children[0]),
            funnelShown: shown(funnel),
            funnelWidth: w(funnel),
            barWidths: Array.from(document.querySelectorAll('#overviewBuildTrend .overview-trend-stack')).map(w)
        };
    })()`);
}

function assertEqualWidths(widths) {
    const min = Math.min(...widths), max = Math.max(...widths);
    assert.ok(max - min <= 1, '卡片宽度不相等：' + widths.join(', '));
}

suite('工作台布局', '/__test__/core/statistics.html', ({ test }) => {
    test('社区版：第一排 3 张卡片等宽且铺满整行', async page => {
        const m = await loadAndMeasure(page, 'ce');
        assert.strictEqual(m.kpiWidths.length, 3);
        assertEqualWidths(m.kpiWidths);
        assert.strictEqual(new Set(m.kpiTops).size, 1, '卡片不在同一行');
        assert.ok(Math.abs(m.kpiSpan - m.gridWidth) <= 1, `卡片没铺满整行：卡片跨度 ${m.kpiSpan}，整行 ${m.gridWidth}`);
    });

    test('社区版：没有发布漏斗时，构建趋势占满整行', async page => {
        const m = await loadAndMeasure(page, 'ce');
        assert.strictEqual(m.funnelShown, false);
        assert.ok(Math.abs(m.trendWidth - m.rowWidth) <= 1, `趋势卡片 ${m.trendWidth}，整行 ${m.rowWidth}`);
    });

    test('企业版（回归）：第一排 4 张卡片等宽且铺满整行', async page => {
        const m = await loadAndMeasure(page, 'ee');
        assert.strictEqual(m.kpiWidths.length, 4);
        assertEqualWidths(m.kpiWidths);
        assert.strictEqual(new Set(m.kpiTops).size, 1, '卡片不在同一行');
        assert.ok(Math.abs(m.kpiSpan - m.gridWidth) <= 1, `卡片没铺满整行：卡片跨度 ${m.kpiSpan}，整行 ${m.gridWidth}`);
    });

    test('企业版（回归）：构建趋势和发布漏斗约 2:1', async page => {
        const m = await loadAndMeasure(page, 'ee');
        assert.strictEqual(m.funnelShown, true);
        const ratio = m.trendWidth / m.funnelWidth;
        assert.ok(Math.abs(ratio - 2) < 0.1, `趋势 ${m.trendWidth} : 漏斗 ${m.funnelWidth} = ${ratio.toFixed(2)}`);
    });

    test('构建趋势的柱子不超过 64px（社区版趋势占满整行时也不变粗）', async page => {
        for (const edition of ['ce', 'ee']) {
            const m = await loadAndMeasure(page, edition);
            assert.strictEqual(m.barWidths.length, 7);
            assert.ok(Math.max(...m.barWidths) <= 64.5, `${edition} 柱宽 ${m.barWidths.join(', ')}，趋势卡片 ${m.trendWidth}`);
        }
    });
});
