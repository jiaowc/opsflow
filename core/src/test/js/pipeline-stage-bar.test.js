'use strict';
/**
 * 界面改版第 ② 批：构建历史的阶段条。
 * - 每段等宽、平分整行（含未执行 / 跳过的虚线段，运行中的段也一样），阶段数相同的两次构建第 N 段上下对齐；
 *   （第 ② 批原为按耗时比例分配宽度，用户反馈不整齐、短段文字被截断，改为等宽；最慢阶段由摘要行表达）
 * - 未执行 / 跳过的阶段是虚线框（跳过的段另显示「已跳过」，见 pipeline-stage-skipped.test.js）；
 * - 颜色只表达状态（取设计变量），失败段实心红；段内放得下显示「名称 · 耗时」，放不下只留颜色，悬停 title 完整；
 * - 阶段条下一行摘要：总耗时、最慢阶段（占比）；失败的构建再加一行失败原因，点击打开该阶段日志；
 * - errorMessage 按文本显示，不执行。
 * fixture：fixtures/pipeline-stage-log.html（真实的 i18n、core.js、utils.js、ui.js、modules/pipeline.js、style.css，fetch 一直挂起）。
 */
const assert = require('node:assert');
const path = require('path');
const { suite } = require(path.join(__dirname, '..', '..', '..', '..', 'scripts', 'dev', 'frontend-test', 'suite'));

const XSS = '<img src="x" onerror="window.__xss = 1"><script>window.__xss = 2</script>';

function stage(id, name, status, ms, extra) {
    return Object.assign({ id: String(id), name, status, durationMillis: ms, durationText: ms + 'ms' }, extra || {});
}

/** 渲染一次构建历史（可指定容器宽度），返回 true */
function renderJs(builds, width) {
    return `(() => {
        const box = document.getElementById('pipelineJobsView');
        box.style.width = ${JSON.stringify(width || '1200px')};
        box.innerHTML = renderPipelineStageViewHtml({ currentPage: 1, pageSize: 10, totalBuilds: ${builds.length}, totalPages: 1, buildHistory: ${JSON.stringify(builds)} });
        fitPipelineStageLabels(box);
        bindPipelineJobsViewDelegation();
        return true;
    })()`;
}

const SEGS = `Array.from(document.querySelectorAll('.pipeline-stage-seg'))`;

suite('构建历史：阶段条', '/__test__/core/pipeline-stage-log.html', ({ test }) => {
    test('每段等宽：耗时 1s / 3s / 6s 的三段宽度相同（误差 ≤ 1px），段上不再写 flex-grow', async page => {
        await page.eval(renderJs([{ jobId: 1, jobNumber: 'B1', status: 'SUCCESS', stages: [
            stage(1, '拉取代码', 'SUCCESS', 1000), stage(2, '构建', 'SUCCESS', 3000), stage(3, '部署', 'SUCCESS', 6000)
        ] }]));
        const r = await page.eval(`${SEGS}.map(el => ({ inline: el.style.flexGrow, w: el.getBoundingClientRect().width }))`);
        assert.deepStrictEqual(r.map(s => s.inline), ['', '', ''], '段上不应有行内 flex-grow：' + JSON.stringify(r));
        const ws = r.map(s => s.w);
        assert.ok(Math.max(...ws) - Math.min(...ws) <= 1, '各段应等宽：' + JSON.stringify(ws));
        assert.deepStrictEqual(page.errors(), []);
    });

    test('未执行 / 跳过的虚线段与其他段等宽，整行铺满', async page => {
        await page.eval(renderJs([{ jobId: 1, jobNumber: 'B1', status: 'FAILED', stages: [
            stage(1, '清理', 'SUCCESS', 10), stage(2, '构建', 'SUCCESS', 600000), stage(3, '镜像', 'FAILURE', 5000),
            stage(4, '上传', 'NOT_EXECUTED', 0), stage(5, '部署', 'SKIPPED', 0)
        ] }]));
        const r = await page.eval(`(() => {
            const bar = document.querySelector('.pipeline-stage-bar');
            const segs = ${SEGS};
            const cs = getComputedStyle(bar);
            const gap = parseFloat(cs.columnGap) || 0;
            return {
                segs: segs.map(el => ({ cls: el.className, w: el.getBoundingClientRect().width, border: getComputedStyle(el).borderTopStyle })),
                used: segs.reduce((sum, el) => sum + el.getBoundingClientRect().width, 0) + gap * (segs.length - 1),
                barW: bar.clientWidth
            };
        })()`);
        const ws = r.segs.map(s => s.w);
        assert.ok(Math.max(...ws) - Math.min(...ws) <= 1, '含未执行段在内各段等宽：' + JSON.stringify(ws));
        assert.ok(/\bis-pending\b/.test(r.segs[3].cls), '未执行用 is-pending：' + r.segs[3].cls);
        assert.ok(/\bis-skipped\b/.test(r.segs[4].cls), '跳过用 is-skipped（见 pipeline-stage-skipped）：' + r.segs[4].cls);
        for (const s of [r.segs[3], r.segs[4]]) {
            assert.strictEqual(s.border, 'dashed');
        }
        assert.ok(Math.abs(r.used - r.barW) <= 1, '各段平分整行：' + r.used + ' / ' + r.barW);
    });

    test('阶段数相同的两次构建（耗时、状态都不同），第 N 段的左边位置对齐', async page => {
        await page.eval(renderJs([
            { jobId: 1, jobNumber: 'B2', status: 'FAILED', stages: [
                stage(1, '拉取代码', 'SUCCESS', 2000), stage(2, '构建', 'FAILURE', 300000), stage(3, '推送', 'NOT_EXECUTED', 0), stage(4, '部署', 'SKIPPED', 0)
            ] },
            { jobId: 2, jobNumber: 'B1', status: 'SUCCESS', stages: [
                stage(1, '拉取代码', 'SUCCESS', 90000), stage(2, '构建', 'SUCCESS', 1000), stage(3, '推送', 'SUCCESS', 45000), stage(4, '部署', 'SUCCESS', 500)
            ] }
        ]));
        const rows = await page.eval(`Array.from(document.querySelectorAll('.pipeline-stage-bar')).map(bar =>
            Array.from(bar.querySelectorAll('.pipeline-stage-seg')).map(el => Math.round(el.getBoundingClientRect().left * 10) / 10))`);
        assert.strictEqual(rows.length, 2);
        rows[0].forEach((left, i) => assert.ok(Math.abs(left - rows[1][i]) <= 1, '第 ' + (i + 1) + ' 段左边应对齐：' + JSON.stringify(rows)));
    });

    test('颜色只表达状态：成功淡绿、失败实心红（--danger）、运行中淡蓝，不再用 ✓✗🔄 字符', async page => {
        await page.eval(renderJs([{ jobId: 1, jobNumber: 'B1', status: 'BUILDING', building: true, stages: [
            stage(1, '拉取代码', 'SUCCESS', 1000), stage(2, '构建', 'FAILURE', 1000), stage(3, '部署', 'IN_PROGRESS', 0, { startTimeMillis: Date.now() - 1000 })
        ] }]));
        const r = await page.eval(`(() => {
            const probe = document.createElement('span');
            document.body.appendChild(probe);
            const color = v => { probe.style.color = ''; probe.style.color = getComputedStyle(document.documentElement).getPropertyValue(v).trim(); return getComputedStyle(probe).color; };
            const segs = ${SEGS};
            return {
                cls: segs.map(el => el.className.split(' ').filter(c => c.startsWith('is-')).join(' ')),
                bg: segs.map(el => getComputedStyle(el).backgroundColor),
                expect: [color('--success-soft'), color('--danger'), color('--info-soft')],
                failedText: getComputedStyle(segs[1]).color,
                white: (probe.style.color = '#fff', getComputedStyle(probe).color),
                text: document.querySelector('.pipeline-stage-bar').textContent
            };
        })()`);
        assert.deepStrictEqual(r.cls, ['is-success', 'is-failed', 'is-running']);
        assert.deepStrictEqual(r.bg, r.expect);
        assert.strictEqual(r.failedText, r.white);
        assert.ok(!/[✓✗🔄○]/u.test(r.text), '段内不再有状态字符：' + r.text);
    });

    test('getStageBg 改用设计变量（函数保留）', async page => {
        const r = await page.eval(`['SUCCESS', 'FAILURE', 'IN_PROGRESS', 'NOT_EXECUTED'].map(getStageBg)`);
        for (const v of r) assert.ok(/^var\(--/.test(v), 'getStageBg 应返回 var(--…)：' + v);
    });

    test('运行中的段与其他段等宽（不再按 now - startTimeMillis 算宽度）', async page => {
        await page.eval(renderJs([{ jobId: 1, jobNumber: 'B1', status: 'BUILDING', building: true, stages: [
            stage(1, '拉取代码', 'SUCCESS', 5000), stage(2, '构建', 'IN_PROGRESS', 0, { startTimeMillis: Date.now() - 600000 }), stage(3, '部署', 'NOT_EXECUTED', 0)
        ] }]));
        const r = await page.eval(`${SEGS}.map(el => ({ cls: el.className, inline: el.style.flexGrow, w: el.getBoundingClientRect().width }))`);
        assert.ok(/\bis-running\b/.test(r[1].cls), r[1].cls);
        assert.strictEqual(r[1].inline, '');
        const ws = r.map(s => s.w);
        assert.ok(Math.max(...ws) - Math.min(...ws) <= 1, '运行中段与其他段等宽：' + JSON.stringify(ws));
    });

    test('段内文字：等宽后短阶段也放得下「名称 · 耗时」，title 完整；点击段仍打开阶段日志（放不下时的三档见 pipeline-stage-label-tiers）', async page => {
        await page.eval(renderJs([{ jobId: 7, jobNumber: 'B1', status: 'SUCCESS', stages: [
            stage(1, '清理空间', 'SUCCESS', 100, { durationText: '0.1s' }), stage(2, '后端构建', 'SUCCESS', 90000, { durationText: '1m 30s' })
        ] }], '700px'));
        const r = await page.eval(`${SEGS}.map(el => {
            const label = el.querySelector('.pipeline-stage-seg-label');
            return { compact: el.classList.contains('is-compact'), visible: !!label && getComputedStyle(label).display !== 'none' && label.getBoundingClientRect().width > 0,
                     label: label ? label.textContent.replace(/\\s+/g, ' ').trim() : '', title: el.getAttribute('title'),
                     action: el.dataset.pipelineAction, job: el.dataset.jobId, sid: el.dataset.stageId, sname: el.dataset.stageName };
        })`);
        assert.strictEqual(r[0].compact, false, '等宽后 0.1s 的短段不再被挤窄');
        assert.strictEqual(r[0].visible, true);
        assert.strictEqual(r[0].label, '清理空间 · 0.1s');
        assert.ok(r[0].title.includes('清理空间') && r[0].title.includes('0.1s'), 'title 完整：' + r[0].title);
        assert.strictEqual(r[1].compact, false);
        assert.strictEqual(r[1].visible, true);
        assert.strictEqual(r[1].label, '后端构建 · 1m 30s');
        assert.ok(r[1].title.includes('后端构建') && r[1].title.includes('1m 30s') && r[1].title.includes(await page.eval(`t('pipeline.status.success')`)));
        assert.deepStrictEqual([r[1].action, r[1].job, r[1].sid, r[1].sname], ['stage-log', '7', '2', '后端构建']);

        await page.click('.pipeline-stage-seg:nth-child(2)');
        await page.waitFor(`!!document.querySelector('#modalContainer .modal-header h3')`);
        const title = await page.eval(`document.querySelector('#modalContainer .modal-header h3').textContent`);
        assert.strictEqual(title, (await page.eval(`t('pipeline.stage.logTitle')`)) + ' - 后端构建');
        assert.deepStrictEqual(page.errors(), []);
    });

    test('摘要行：阶段合计、最慢阶段（占比），同一基准：1s / 3s / 6s → 阶段合计 10s、最慢 60%', async page => {
        await page.eval(renderJs([{ jobId: 1, jobNumber: 'B1', status: 'SUCCESS', totalDurationText: '10s', stages: [
            stage(1, '拉取代码', 'SUCCESS', 1000, { durationText: '1s' }), stage(2, '构建', 'SUCCESS', 3000, { durationText: '3s' }), stage(3, '部署', 'SUCCESS', 6000, { durationText: '6s' })
        ] }]));
        const text = await page.eval(`document.querySelector('.pipeline-stage-summary').textContent.replace(/\\s+/g, ' ').trim()`);
        assert.strictEqual(text, '阶段合计 10s · 最慢：部署 6s（60%）');
    });

    test('摘要行：头部总耗时与阶段合计不同时，摘要仍显示阶段合计（头部不变）', async page => {
        await page.eval(renderJs([{ jobId: 1, jobNumber: 'B1', status: 'SUCCESS', totalDurationText: '4m 0s', stages: [
            stage(1, '拉取代码', 'SUCCESS', 30000, { durationText: '30s' }), stage(2, '后端构建', 'SUCCESS', 90000, { durationText: '1m 30s' })
        ] }]));
        const r = await page.eval(`({
            summary: document.querySelector('.pipeline-stage-summary').textContent.replace(/\\s+/g, ' ').trim(),
            header: Array.from(document.querySelectorAll('.pipeline-build-meta')).map(el => el.textContent.trim())
        })`);
        assert.strictEqual(r.summary, '阶段合计 2m 0s · 最慢：后端构建 1m 30s（75%）');
        assert.ok(r.header.includes('4m 0s'), '头部总耗时不变：' + JSON.stringify(r.header));
    });

    test('摘要行：运行中阶段按 now - startTimeMillis 计入阶段合计', async page => {
        await page.eval(renderJs([{ jobId: 1, jobNumber: 'B1', status: 'BUILDING', building: true, totalDurationText: '-', stages: [
            stage(1, '拉取代码', 'SUCCESS', 10000, { durationText: '10s' }), stage(2, '构建', 'IN_PROGRESS', 0, { startTimeMillis: Date.now() - 30000 })
        ] }]));
        const text = await page.eval(`document.querySelector('.pipeline-stage-summary').textContent.replace(/\\s+/g, ' ').trim()`);
        assert.ok(/^阶段合计 4[01]s · 最慢：构建 3[01]s（75%）$/.test(text), text);
    });
});

suite('构建历史：失败原因', '/__test__/core/pipeline-stage-log.html', ({ test }) => {
    test('失败构建：阶段条下显示「失败于「阶段名」：错误首行」，点击打开该阶段日志', async page => {
        await page.eval(renderJs([{ jobId: 8, jobNumber: 'B2', status: 'FAILED', stages: [
            stage(1, '拉取代码', 'SUCCESS', 1000), stage(2, '后端构建', 'FAILURE', 3000, { errorMessage: 'BUILD FAILURE: 编译失败' }), stage(3, '部署', 'NOT_EXECUTED', 0)
        ] }]));
        const r = await page.eval(`(() => {
            const el = document.querySelector('.pipeline-stage-failure');
            return el && { text: el.textContent.replace(/\\s+/g, ' ').trim(), action: el.dataset.pipelineAction, job: el.dataset.jobId, sid: el.dataset.stageId, sname: el.dataset.stageName };
        })()`);
        assert.ok(r, '应有失败原因行');
        assert.ok(r.text.includes('后端构建') && r.text.includes('BUILD FAILURE: 编译失败'), r.text);
        assert.deepStrictEqual([r.action, r.job, r.sid, r.sname], ['stage-log', '8', '2', '后端构建']);
        await page.click('.pipeline-stage-failure');
        await page.waitFor(`!!document.querySelector('#modalContainer .modal-header h3')`);
        const title = await page.eval(`document.querySelector('#modalContainer .modal-header h3').textContent`);
        assert.strictEqual(title, (await page.eval(`t('pipeline.stage.logTitle')`)) + ' - 后端构建');
        assert.deepStrictEqual(page.errors(), []);
    });

    test('没有 errorMessage 时兜底「点击查看日志」；成功构建没有失败原因行', async page => {
        await page.eval(renderJs([
            { jobId: 9, jobNumber: 'B3', status: 'FAILED', stages: [stage(1, '拉取代码', 'FAILURE', 100)] },
            { jobId: 10, jobNumber: 'B4', status: 'SUCCESS', stages: [stage(1, '拉取代码', 'SUCCESS', 100)] }
        ]));
        const r = await page.eval(`Array.from(document.querySelectorAll('.pipeline-build-card')).map(c => {
            const el = c.querySelector('.pipeline-stage-failure');
            return el ? el.textContent.replace(/\\s+/g, ' ').trim() : null;
        })`);
        assert.ok(r[0] && r[0].includes('拉取代码') && r[0].includes(await page.eval(`t('pipeline.stage.failureFallback')`)), String(r[0]));
        assert.strictEqual(r[1], null);
    });

    test('errorMessage 按文本显示，含 <script> 也不执行', async page => {
        await page.eval(renderJs([{ jobId: 8, jobNumber: 'B2', status: 'FAILED', stages: [
            stage(2, '构建', 'FAILURE', 100, { errorMessage: XSS })
        ] }]));
        await page.eval(`new Promise(r => setTimeout(() => r(true), 300))`);
        const r = await page.eval(`(() => {
            const el = document.querySelector('.pipeline-stage-failure');
            return { text: el.textContent, imgs: el.querySelectorAll('img, script').length, xss: window.__xss === undefined ? null : window.__xss };
        })()`);
        assert.ok(r.text.includes(XSS), r.text);
        assert.strictEqual(r.imgs, 0);
        assert.strictEqual(r.xss, null);
    });
});
