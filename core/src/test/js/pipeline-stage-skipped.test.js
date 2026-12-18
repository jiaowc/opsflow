'use strict';
/**
 * 构建历史阶段条里的「已跳过」（走查 W1）：回滚时跳过的测试、代码扫描步骤，状态是 SKIPPED，
 * 原来和从没执行的阶段一样是空白虚线段、悬停提示「未执行」。
 * 现在单独一类 is-skipped：仍是虚线框，段内显示「阶段名 · 已跳过」，悬停提示「已跳过」；不计入阶段合计和最慢阶段。
 * fixture：fixtures/pipeline-stage-log.html（真实的 i18n、core.js、utils.js、ui.js、modules/pipeline.js、style.css）。
 */
const assert = require('node:assert');
const path = require('path');
const { suite } = require(path.join(__dirname, '..', '..', '..', '..', 'scripts', 'dev', 'frontend-test', 'suite'));

function stage(id, name, status, ms, extra) {
    return Object.assign({ id: String(id), name, status, durationMillis: ms, durationText: ms + 'ms' }, extra || {});
}

const BUILD = { jobId: 3, jobNumber: 'B3', status: 'SUCCESS', stages: [
    stage(1, '拉取代码', 'SUCCESS', 2000, { durationText: '2s' }),
    stage(2, '部署后测试', 'SKIPPED', 0, { durationText: '0ms' }),
    stage(3, '部署', 'SUCCESS', 6000, { durationText: '6s' }),
    stage(4, '通知', 'NOT_EXECUTED', 0)
] };

function render(locale) {
    return `(() => {
        ${locale ? `setLocale(${JSON.stringify(locale)});` : ''}
        const box = document.getElementById('pipelineJobsView');
        box.style.width = '1200px';
        box.innerHTML = renderPipelineStageViewHtml({ currentPage: 1, pageSize: 10, totalBuilds: 1, totalPages: 1, buildHistory: [${JSON.stringify(BUILD)}] });
        fitPipelineStageLabels(box);
        return Array.from(document.querySelectorAll('.pipeline-stage-seg')).map(el => {
            const label = el.querySelector('.pipeline-stage-seg-label');
            return { cls: el.className, title: el.getAttribute('title'), border: getComputedStyle(el).borderTopStyle,
                     label: label ? label.textContent.replace(/\\s+/g, ' ').trim() : '' };
        });
    })()`;
}

suite('构建历史：已跳过的阶段', '/__test__/core/pipeline-stage-log.html', ({ test }) => {
    test('SKIPPED 段用 is-skipped（不是 is-pending），虚线框，段内和悬停都是「已跳过」', async page => {
        const segs = await page.eval(render());
        const s = segs[1];
        assert.ok(/\bis-skipped\b/.test(s.cls) && !/\bis-pending\b/.test(s.cls), s.cls);
        assert.strictEqual(s.border, 'dashed');
        assert.strictEqual(s.label, '部署后测试 · 已跳过');
        assert.ok(s.title.includes('部署后测试') && s.title.includes('已跳过'), s.title);
        assert.ok(!s.title.includes('未执行'), s.title);
        assert.deepStrictEqual(page.errors(), []);
    });

    test('从没执行的阶段仍是 is-pending、空白，悬停「未执行」', async page => {
        const s = (await page.eval(render()))[3];
        assert.ok(/\bis-pending\b/.test(s.cls), s.cls);
        assert.strictEqual(s.label, '');
        assert.ok(s.title.includes('未执行'), s.title);
    });

    test('已跳过的阶段不计入阶段合计和最慢阶段', async page => {
        await page.eval(render());
        const text = await page.eval(`document.querySelector('.pipeline-stage-summary').textContent.replace(/\\s+/g, ' ').trim()`);
        assert.strictEqual(text, '阶段合计 8s · 最慢：部署 6s（75%）');
    });

    test('英文界面：Skipped', async page => {
        const s = (await page.eval(render('en')))[1];
        assert.strictEqual(s.label, '部署后测试 · Skipped');
        assert.ok(s.title.includes('Skipped') && !s.title.includes('Not run'), s.title);
    });
});
