'use strict';
/**
 * 构建历史阶段条段内文字分三档（第 ② 批阶段条的补充）：
 * 1. 放得下「阶段名 · 耗时」→ 原样显示；
 * 2. 放不下 → 只显示阶段名（is-name-only，去掉「· 耗时」），阶段名仍放不下时末尾省略号；
 * 3. 连约两个汉字（2 × 段内字号）都放不下 → 只留颜色（is-compact，语义不变）。
 * 悬停 title「阶段名 · 耗时 · 状态」、data-*、点击打开日志不变；窗口 resize 后重算；失败段红底白字同样适用。
 * fixture：fixtures/pipeline-stage-log.html（真实的 i18n、core.js、utils.js、ui.js、modules/pipeline.js、style.css）。
 */
const assert = require('node:assert');
const path = require('path');
const { suite } = require(path.join(__dirname, '..', '..', '..', '..', 'scripts', 'dev', 'frontend-test', 'suite'));

function stage(id, name, status, ms, durationText) {
    return { id: String(id), name, status, durationMillis: ms, durationText };
}

/** 渲染一次构建，再把每段固定成给定宽度（px）后调用 fitPipelineStageLabels，返回每段的档位和可见文字 */
function renderFixed(stages, widths) {
    return `(() => {
        const box = document.getElementById('pipelineJobsView');
        box.style.width = '1200px';
        box.innerHTML = renderPipelineStageViewHtml({ currentPage: 1, pageSize: 10, totalBuilds: 1, totalPages: 1,
            buildHistory: [{ jobId: 7, jobNumber: 'B1', status: ${JSON.stringify(stages.some(s => s.status === 'FAILED') ? 'FAILED' : 'SUCCESS')}, stages: ${JSON.stringify(stages)} }] });
        const segs = Array.from(box.querySelectorAll('.pipeline-stage-seg'));
        ${JSON.stringify(widths)}.forEach((w, i) => { segs[i].style.flex = '0 0 ' + w + 'px'; segs[i].style.minWidth = '0'; });
        fitPipelineStageLabels(box);
        bindPipelineJobsViewDelegation();
        return true;
    })()`;
}

// fitPipelineStageLabels：段内可用宽度 = 段宽 - 12
const PAD = 12;

/**
 * 在本机字体下量出一段的全文宽（「阶段名 · 耗时」）、阶段名宽和「两个汉字」宽（2 × 段内字号）。
 * 段放在 400px 宽处，必然放得下全文。不写死段宽：同一段文字在 macOS 和 CI 的 Linux 上宽度不同
 * （「拉取代码 · 2s」约 73px 对 61px），写死 72px 在 Linux 上只有 1px 余量。
 */
async function measure(page, name, status, durationText) {
    await page.eval(renderFixed([stage(1, name, status, 2000, durationText)], [400]));
    return page.eval(`(() => {
        const seg = document.querySelector('#pipelineJobsView .pipeline-stage-seg');
        const label = seg.querySelector('.pipeline-stage-seg-label');
        return { full: label.scrollWidth,
                 name: label.querySelector('.pipeline-stage-seg-name').getBoundingClientRect().width,
                 twoChars: 2 * parseFloat(getComputedStyle(seg).fontSize) };
    })()`);
}

/** 可用宽度落在 lo 与 hi 正中间的段宽；两边余量不足 4px 时直接报出量到的宽度，不让断言误判成功能问题 */
function segBetween(lo, hi, what, measured) {
    assert.ok(hi - lo >= 8, what + '：两档宽度相差不足 8px，无法取到稳定的段宽 ' + JSON.stringify(measured));
    return Math.round(PAD + (lo + hi) / 2);
}

const STATE = `Array.from(document.querySelectorAll('#pipelineJobsView .pipeline-stage-seg')).map(el => {
    const label = el.querySelector('.pipeline-stage-seg-label');
    const shown = !!label && getComputedStyle(label).display !== 'none' && label.getBoundingClientRect().width > 0;
    return {
        cls: el.className,
        compact: el.classList.contains('is-compact'),
        nameOnly: el.classList.contains('is-name-only'),
        text: shown ? label.innerText.replace(/\\s+/g, ' ').trim() : '',
        cut: shown && label.scrollWidth > label.clientWidth + 1,
        ellipsis: shown && getComputedStyle(label).textOverflow === 'ellipsis',
        overflowSeg: el.scrollWidth > el.clientWidth + 1,
        title: el.getAttribute('title'),
        data: [el.dataset.pipelineAction, el.dataset.jobId, el.dataset.stageId, el.dataset.stageName]
    };
})`;

suite('构建历史：阶段条段内文字三档', '/__test__/core/pipeline-stage-log.html', ({ test }) => {
    test('宽段显示「阶段名 · 耗时」；中段只显示阶段名不含耗时；窄段无字且 is-compact', async page => {
        const m = await measure(page, '拉取代码', 'SUCCESS', '2s');
        // 中段：可用宽度在「阶段名」与「全文」正中间；窄段 24px（可用 12px）远小于两个汉字，与字体无关
        const midWidth = segBetween(m.name, m.full, '中段', m);
        await page.eval(renderFixed([
            stage(1, '拉取代码', 'SUCCESS', 2000, '2s'),
            stage(2, '拉取代码', 'SUCCESS', 2000, '2s'),
            stage(3, '拉取代码', 'SUCCESS', 2000, '2s')
        ], [200, midWidth, 24]));
        const [wide, mid, narrow] = await page.eval(STATE);
        assert.strictEqual(wide.text, '拉取代码 · 2s', JSON.stringify(wide));
        assert.strictEqual(wide.compact || wide.nameOnly, false);
        assert.strictEqual(mid.nameOnly, true, '中段应只显示阶段名：' + JSON.stringify(mid));
        assert.strictEqual(mid.compact, false);
        assert.strictEqual(mid.text, '拉取代码');
        assert.strictEqual(mid.cut, false, '四个字放得下，不省略');
        assert.strictEqual(narrow.compact, true, JSON.stringify(narrow));
        assert.strictEqual(narrow.nameOnly, false);
        assert.strictEqual(narrow.text, '');
        for (const s of [wide, mid, narrow]) {
            assert.strictEqual(s.title, '拉取代码 · 2s · ' + await page.eval(`t('pipeline.status.success')`));
            assert.strictEqual(s.overflowSeg, false, '文字不溢出段：' + s.cls);
        }
        assert.deepStrictEqual(mid.data, ['stage-log', '7', '2', '拉取代码']);
    });

    test('中段阶段名过长：只显示阶段名并以省略号结尾，title 完整；点击仍打开该阶段日志', async page => {
        const m = await measure(page, '依赖安装与缓存预热', 'SUCCESS', '3s');
        // 可用宽度在「两个汉字」与「阶段名」正中间：放不下阶段名（要省略），但不到只留颜色的程度
        const width = segBetween(m.twoChars, m.name, '长阶段名', m);
        await page.eval(renderFixed([
            stage(1, '依赖安装与缓存预热', 'SUCCESS', 3000, '3s'),
            stage(2, '构建', 'SUCCESS', 30000, '30s')
        ], [width, 400]));
        const [long] = await page.eval(STATE);
        assert.strictEqual(long.nameOnly, true, JSON.stringify(long));
        assert.strictEqual(long.compact, false);
        assert.ok(long.cut && long.ellipsis, '应省略：' + JSON.stringify(long));
        assert.ok(!long.text.includes('3s') && !long.text.includes('·'), '不含耗时：' + long.text);
        assert.ok(long.title.startsWith('依赖安装与缓存预热 · 3s · '), long.title);

        await page.click('.pipeline-stage-seg:nth-child(1)');
        await page.waitFor(`!!document.querySelector('#modalContainer .modal-header h3')`);
        const title = await page.eval(`document.querySelector('#modalContainer .modal-header h3').textContent`);
        assert.strictEqual(title, (await page.eval(`t('pipeline.stage.logTitle')`)) + ' - 依赖安装与缓存预热');
        assert.deepStrictEqual(page.errors(), []);
    });

    test('失败段红底白字同样分档：中等宽度只显示阶段名', async page => {
        const m = await measure(page, '单元测试', 'FAILED', '2s');
        const width = segBetween(m.name, m.full, '失败中段', m);
        await page.eval(renderFixed([
            stage(1, '单元测试', 'FAILED', 2000, '2s'),
            stage(2, '构建', 'SUCCESS', 30000, '30s')
        ], [width, 400]));
        const [failed] = await page.eval(STATE);
        assert.ok(/\bis-failed\b/.test(failed.cls));
        assert.strictEqual(failed.nameOnly, true, JSON.stringify(failed));
        assert.strictEqual(failed.text, '单元测试');
    });

    test('窗口 resize 后重算：变窄从全文降到只显示阶段名，再变宽恢复全文', async page => {
        await page.eval(`(() => {
            const box = document.getElementById('pipelineJobsView');
            box.style.width = '1600px';
            box.innerHTML = renderPipelineStageViewHtml({ currentPage: 1, pageSize: 10, totalBuilds: 1, totalPages: 1,
                buildHistory: [{ jobId: 7, jobNumber: 'B1', status: 'SUCCESS', stages: [
                    { id: '1', name: '拉取代码', status: 'SUCCESS', durationMillis: 2000, durationText: '2s' },
                    { id: '2', name: '构建', status: 'SUCCESS', durationMillis: 28000, durationText: '28s' }] }] });
            fitPipelineStageLabels(box);
            bindPipelineStageLabelResize();
            return true;
        })()`);
        const first = (await page.eval(STATE))[0];
        assert.strictEqual(first.text, '拉取代码 · 2s', JSON.stringify(first));

        // 不写死容器宽度：文字宽度随系统字体变（macOS 苹方「拉取代码 · 2s」约 73px，CI 的 Linux Chrome 约 61px），
        // 写死 1100px 在 Linux 上第一段可用宽度 69px 仍放得下全文，不会降级。改为先量出本机字体下「全文」和
        // 「阶段名」的宽度，再按段宽随容器宽度线性变化（flex 按耗时比例）反推容器宽度，让第一段可用宽度
        // （段宽 - 12）落在「放得下阶段名、放不下全文」的正中间，以及比全文宽出 30px
        const SEG = `document.querySelector('#pipelineJobsView .pipeline-stage-seg')`;
        const text = await page.eval(`(() => {
            const label = ${SEG}.querySelector('.pipeline-stage-seg-label');
            return { full: label.scrollWidth, name: label.querySelector('.pipeline-stage-seg-name').getBoundingClientRect().width };
        })()`);
        assert.ok(text.full - text.name >= 8, '全文应明显宽于阶段名：' + JSON.stringify(text));
        const segAt = w => page.eval(`(document.getElementById('pipelineJobsView').style.width = '${w}px', ${SEG}.getBoundingClientRect().width)`);
        const [s1, s2] = [await segAt(1600), await segAt(1000)];
        const boxFor = segWidth => Math.round(1000 + (segWidth - s2) * 600 / (s1 - s2));
        await segAt(1600);

        // 按类名变化等重算完成（resize 有 100ms 防抖），不按固定时长等，机器慢也不误判
        const resizeTo = async (w, done) => {
            await page.eval(`(document.getElementById('pipelineJobsView').style.width = '${w}px', window.dispatchEvent(new Event('resize')), true)`);
            // 超时不在这里抛，交给下面的断言报出实际状态
            await page.waitFor(`(() => { const c = ${SEG}.classList; return ${done}; })()`, 3000).catch(() => {});
            return (await page.eval(STATE))[0];
        };
        // 变窄：可用宽度在阶段名与全文之间 → 只显示阶段名
        const narrowBox = boxFor(12 + (text.name + text.full) / 2);
        const narrow = await resizeTo(narrowBox, `c.contains('is-name-only') || c.contains('is-compact')`);
        assert.strictEqual(narrow.nameOnly, true, '容器 ' + narrowBox + 'px：' + JSON.stringify(narrow));
        assert.strictEqual(narrow.compact, false);
        assert.strictEqual(narrow.text, '拉取代码');
        // 变宽：可用宽度比全文宽 30px → 恢复全文
        const wideBox = boxFor(12 + text.full + 30);
        const wide = await resizeTo(wideBox, `!c.contains('is-name-only') && !c.contains('is-compact')`);
        assert.strictEqual(wide.nameOnly || wide.compact, false, '容器 ' + wideBox + 'px：' + JSON.stringify(wide));
        assert.strictEqual(wide.text, '拉取代码 · 2s');
    });
});
