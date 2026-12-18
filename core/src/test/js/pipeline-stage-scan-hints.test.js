'use strict';
/**
 * 代码扫描的排查方向（代码扫描实测 S3）：
 * - 没拿到门禁结果（gate UNKNOWN）且后端给了 reason 时，阶段卡片和日志弹窗显示具体原因（连不上 SonarQube、Token 无效……），
 *   不认识的 reason 仍显示「没拿到质量门禁结果」；
 * - 门禁未通过且有 gateConditions 时，卡片的悬停提示带上前两条，日志弹窗列出全部未通过的条件（GT 显示为 ≤、LT 为 ≥ 的要求）；
 * - 条件里的字符串按文本显示；中英文。
 * fixture：fixtures/pipeline-stage-log.html（真实的 i18n、core.js、utils.js、ui.js、modules/pipeline.js、style.css）。
 */
const assert = require('node:assert');
const path = require('path');
const { suite } = require(path.join(__dirname, '..', '..', '..', '..', 'scripts', 'dev', 'frontend-test', 'suite'));

const XSS = '<img src="x" onerror="window.__xss = 1">';
const CONDITIONS = [
    { metric: 'code_smells', comparator: 'GT', threshold: '0', actual: '517' },
    { metric: 'new_coverage', comparator: 'LT', threshold: '80', actual: '12.5' },
    { metric: 'bugs', comparator: 'GT', threshold: '0', actual: '3' }
];

function stage(report) {
    return { id: '9', name: '代码扫描', status: 'FAILURE', durationMillis: 1000, durationText: '1s', stepType: 'code_scan', report };
}

function renderCard(report, locale) {
    return `(() => {
        ${locale ? `setLocale(${JSON.stringify(locale)});` : ''}
        const box = document.getElementById('pipelineJobsView');
        box.style.width = '1200px';
        box.innerHTML = renderPipelineStageViewHtml({ currentPage: 1, pageSize: 10, totalBuilds: 1, totalPages: 1,
            buildHistory: [{ jobId: 1, jobNumber: 'B1', status: 'FAILED', stages: [${JSON.stringify(stage(report))}] }] });
        const el = document.querySelector('.pipeline-stage-report');
        return { text: el.textContent.replace(/\\s+/g, ' ').trim(), title: el.getAttribute('title'),
                 gate: el.querySelector('.stage-report-gate').textContent.trim() };
    })()`;
}

function popup(report, locale) {
    return `(() => {
        ${locale ? `setLocale(${JSON.stringify(locale)});` : ''}
        const holder = document.createElement('div');
        holder.innerHTML = renderPipelineStageLogReport(${JSON.stringify(report)});
        document.body.appendChild(holder);
        return { text: holder.textContent.replace(/\\s+/g, ' ').trim(),
                 items: Array.from(holder.querySelectorAll('.stage-report-condition')).map(li => li.textContent.replace(/\\s+/g, ' ').trim()),
                 imgs: holder.querySelectorAll('img').length };
    })()`;
}

suite('代码扫描：失败原因和未通过的门禁条件', '/__test__/core/pipeline-stage-log.html', ({ test }) => {
    test('没拿到门禁结果时按 reason 显示具体原因（卡片和悬停提示）', async page => {
        const cases = {
            unreachable: '连不上 SonarQube',
            unauthorized: 'Token 无效或没有分析权限',
            scanner_missing: '构建节点没有扫描器',
            plugin_prefix: '找不到 sonar 插件',
            jdk: '构建节点 JDK 版本太低'
        };
        for (const [reason, text] of Object.entries(cases)) {
            const r = await page.eval(renderCard({ kind: 'code_scan', gate: 'UNKNOWN', reason }));
            assert.strictEqual(r.gate, text, reason);
            assert.ok(r.title.includes(text), r.title);
        }
        assert.deepStrictEqual(page.errors(), []);
    });

    test('不认识的 reason、没有 reason：仍是「没拿到质量门禁结果」', async page => {
        assert.strictEqual((await page.eval(renderCard({ kind: 'code_scan', gate: 'UNKNOWN', reason: 'whatever' }))).gate, '没拿到质量门禁结果');
        assert.strictEqual((await page.eval(renderCard({ kind: 'code_scan', gate: 'UNKNOWN' }))).gate, '没拿到质量门禁结果');
    });

    test('门禁未通过：卡片仍写「质量门禁未通过」，悬停提示带前两条条件', async page => {
        const r = await page.eval(renderCard({ kind: 'code_scan', gate: 'ERROR', gateConditions: CONDITIONS }));
        assert.strictEqual(r.gate, '质量门禁未通过');
        assert.ok(r.title.includes('code_smells：517（要求 ≤ 0）'), r.title);
        assert.ok(r.title.includes('new_coverage：12.5（要求 ≥ 80）'), r.title);
        assert.ok(!r.title.includes('bugs'), '悬停只带前两条：' + r.title);
    });

    test('日志弹窗：列出全部未通过的条件；没有条件时不出现列表', async page => {
        const r = await page.eval(popup({ kind: 'code_scan', gate: 'ERROR', gateConditions: CONDITIONS }));
        assert.ok(r.text.includes('未通过的条件'), r.text);
        assert.deepStrictEqual(r.items, ['code_smells：517（要求 ≤ 0）', 'new_coverage：12.5（要求 ≥ 80）', 'bugs：3（要求 ≤ 0）']);
        const none = await page.eval(popup({ kind: 'code_scan', gate: 'ERROR' }));
        assert.deepStrictEqual(none.items, []);
        assert.ok(!none.text.includes('未通过的条件'), none.text);
    });

    test('日志弹窗：没拿到门禁结果时显示具体原因', async page => {
        const r = await page.eval(popup({ kind: 'code_scan', gate: 'UNKNOWN', reason: 'unauthorized' }));
        assert.ok(r.text.includes('Token 无效或没有分析权限'), r.text);
        assert.ok(!r.text.includes('没拿到质量门禁结果'), r.text);
    });

    test('条件里的字符串按文本显示', async page => {
        const r = await page.eval(popup({ kind: 'code_scan', gate: 'ERROR', gateConditions: [{ metric: XSS, comparator: 'GT', threshold: '0', actual: XSS }] }));
        assert.strictEqual(r.imgs, 0);
        assert.strictEqual(await page.eval('window.__xss || 0'), 0);
        assert.ok(r.items[0].includes('<img'), r.items[0]);
    });

    test('英文界面', async page => {
        const card = await page.eval(renderCard({ kind: 'code_scan', gate: 'UNKNOWN', reason: 'unreachable' }, 'en'));
        assert.strictEqual(card.gate, 'Cannot reach SonarQube');
        const r = await page.eval(popup({ kind: 'code_scan', gate: 'ERROR', gateConditions: CONDITIONS.slice(0, 1) }, 'en'));
        assert.ok(r.text.includes('Failed conditions'), r.text);
        assert.deepStrictEqual(r.items, ['code_smells: 517 (required ≤ 0)']);
    });
});
