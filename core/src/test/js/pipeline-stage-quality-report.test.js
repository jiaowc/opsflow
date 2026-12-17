'use strict';
/**
 * 质量步骤的阶段结果（接口约定 quality-steps-api.md §2：阶段对象和日志接口多了 stepType、report）。
 * - 构建历史的阶段卡片：阶段条下多一行，测试显示 通过 / 失败 / 跳过 数，「只提示不中断」且有失败时失败数是黄色；
 *   代码扫描显示门禁结果；点击打开该阶段日志；阶段段和列表小阶段格只在 title 里加摘要。
 * - 日志弹窗：日志上方是结果条，测试列出失败用例（可折叠，截断时提示其余见日志），没找到报告时说明只按退出码判断；
 *   代码扫描显示门禁结果和「在 SonarQube 中查看」链接（只接受 http/https，新窗口打开）。
 * - report 里的字符串都按文本显示。
 * fixture：fixtures/pipeline-stage-log.html（真实的 i18n、core.js、utils.js、ui.js、modules/pipeline.js、style.css）。
 */
const assert = require('node:assert');
const path = require('path');
const { suite } = require(path.join(__dirname, '..', '..', '..', '..', 'scripts', 'dev', 'frontend-test', 'suite'));

const XSS = '<img src="x" onerror="window.__xss = 1">';

function testReport(extra) {
    return Object.assign({ kind: 'test', mode: 'fail', total: 130, passed: 125, failed: 2, skipped: 3, files: 12,
        reportsMissing: false, failedCases: [], truncated: false }, extra || {});
}

function stage(id, name, status, extra) {
    return Object.assign({ id: String(id), name, status, durationMillis: 1000, durationText: '1s', stepType: null, report: null }, extra || {});
}

function renderJs(builds) {
    return `(() => {
        const box = document.getElementById('pipelineJobsView');
        box.style.width = '1200px';
        box.innerHTML = renderPipelineStageViewHtml({ currentPage: 1, pageSize: 10, totalBuilds: ${builds.length}, totalPages: 1, buildHistory: ${JSON.stringify(builds)} });
        fitPipelineStageLabels(box);
        bindPipelineJobsViewDelegation();
        return true;
    })()`;
}

/** 日志接口返回固定内容，其他请求返回空对象 */
function stubLog(page, logData) {
    return page.eval(`(() => {
        window.__logUrls = [];
        window.fetch = url => {
            const u = String(url);
            const json = body => Promise.resolve(new Response(JSON.stringify(body), { status: 200 }));
            if (/\\/stage\\/[^/]+\\/log/.test(u)) {
                window.__logUrls.push(u);
                return json(${JSON.stringify(Object.assign({ log: 'line1\\n', nextOffset: 6, size: 6, eof: true, running: false }, logData))});
            }
            return json({});
        };
        return true;
    })()`);
}

async function openLog(page) {
    await page.eval(`(showPipelineStageLog('1', '5', '测试'), true)`);
    await page.waitFor(`!!document.querySelector('#pipelineStageLogBox pre')`);
}

suite('质量步骤：阶段结果', '/__test__/core/pipeline-stage-log.html', ({ test }) => {
    test('阶段卡片：测试阶段多一行 通过 / 失败 / 跳过 数；fail 模式失败数是红色', async page => {
        await page.eval(renderJs([{ jobId: 1, jobNumber: 'B1', status: 'FAILED', stages: [
            stage(1, '拉取代码', 'SUCCESS'),
            stage(2, '单元测试', 'FAILED', { stepType: 'test', report: testReport() })
        ] }]));
        const r = await page.eval(`(() => {
            const items = Array.from(document.querySelectorAll('.pipeline-stage-reports .pipeline-stage-report'));
            return items.map(el => ({
                text: el.textContent.replace(/\\s+/g, ' ').trim(),
                stageId: el.getAttribute('data-stage-id'),
                action: el.getAttribute('data-pipeline-action'),
                passed: el.querySelector('.is-passed') && el.querySelector('.is-passed').textContent.trim(),
                failed: el.querySelector('.is-failed') && el.querySelector('.is-failed').textContent.trim(),
                skipped: el.querySelector('.is-skipped') && el.querySelector('.is-skipped').textContent.trim(),
                failedColor: el.querySelector('.is-failed') && getComputedStyle(el.querySelector('.is-failed')).color,
                danger: getComputedStyle(document.documentElement).getPropertyValue('--danger-text').trim()
            }));
        })()`);
        assert.strictEqual(r.length, 1, JSON.stringify(r));
        assert.match(r[0].text, /单元测试/);
        assert.strictEqual(r[0].stageId, '2');
        assert.strictEqual(r[0].action, 'stage-log');
        assert.match(r[0].passed, /125/);
        assert.match(r[0].failed, /2/);
        assert.match(r[0].skipped, /3/);
        assert.strictEqual(r[0].failedColor, 'rgb(185, 28, 28)');
        assert.deepStrictEqual(page.errors(), []);
    });

    test('阶段卡片：「只提示不中断」且有失败时，失败数用黄色（阶段本身是成功）', async page => {
        await page.eval(renderJs([{ jobId: 1, jobNumber: 'B1', status: 'SUCCESS', stages: [
            stage(2, '冒烟测试', 'SUCCESS', { stepType: 'test', report: testReport({ mode: 'warn' }) })
        ] }]));
        const r = await page.eval(`(() => {
            const el = document.querySelector('.pipeline-stage-report .is-failed');
            return { cls: el.className, color: getComputedStyle(el).color };
        })()`);
        assert.match(r.cls, /is-warn/);
        assert.strictEqual(r.color, 'rgb(180, 83, 9)');
    });

    test('阶段卡片：代码扫描显示门禁结果；没有报告的阶段、普通阶段不加这一行', async page => {
        await page.eval(renderJs([
            { jobId: 1, jobNumber: 'B1', status: 'FAILED', stages: [
                stage(1, '代码扫描', 'FAILED', { stepType: 'code_scan', report: { kind: 'code_scan', gate: 'ERROR', projectKey: 'demo', dashboardUrl: 'http://sonar/x' } })
            ] },
            { jobId: 2, jobNumber: 'B2', status: 'SUCCESS', stages: [
                stage(1, '代码扫描', 'SUCCESS', { stepType: 'code_scan', report: { kind: 'code_scan', gate: 'OK' } }),
                stage(2, '单元测试', 'RUNNING', { stepType: 'test', report: null })
            ] },
            { jobId: 3, jobNumber: 'B3', status: 'SUCCESS', stages: [stage(1, '构建', 'SUCCESS')] }
        ]));
        const r = await page.eval(`Array.from(document.querySelectorAll('.pipeline-build-card')).map(card =>
            Array.from(card.querySelectorAll('.pipeline-stage-report')).map(el => el.textContent.replace(/\\s+/g, ' ').trim()))`);
        assert.strictEqual(r[0].length, 1);
        assert.match(r[0][0], /质量门禁未通过/);
        assert.strictEqual(r[1].length, 1);
        assert.match(r[1][0], /质量门禁通过/);
        assert.deepStrictEqual(r[2], []);
    });

    test('阶段段和列表小阶段格：只在 title 里加摘要', async page => {
        await page.eval(renderJs([{ jobId: 1, jobNumber: 'B1', status: 'SUCCESS', stages: [
            stage(2, '单元测试', 'SUCCESS', { stepType: 'test', report: testReport({ failed: 0, passed: 127 }) })
        ] }]));
        const segTitle = await page.eval(`document.querySelector('.pipeline-stage-seg').getAttribute('title')`);
        assert.match(segTitle, /通过 127/);
        assert.match(segTitle, /失败 0/);
        await page.eval(`(() => {
            document.getElementById('pipelineJobsView').innerHTML = renderMiniStagesForJob({ id: '1', latestStages: [
                ${JSON.stringify(stage(3, '代码扫描', 'SUCCESS', { stepType: 'code_scan', report: { kind: 'code_scan', gate: 'NONE' } }))}
            ] });
            return true;
        })()`);
        const mini = await page.eval(`({ title: document.querySelector('.pipeline-mini-stage').getAttribute('title'), text: document.querySelector('.pipeline-mini-stage').textContent.replace(/\\s+/g, ' ').trim() })`);
        assert.match(mini.title, /未等待质量门禁/);
        assert.doesNotMatch(mini.text, /门禁/);
    });

    test('点击阶段卡片里的结果行打开该阶段日志', async page => {
        await stubLog(page, { stepType: 'test', report: testReport() });
        await page.eval(renderJs([{ jobId: 9, jobNumber: 'B9', status: 'FAILED', stages: [
            stage(4, '单元测试', 'FAILED', { stepType: 'test', report: testReport() })
        ] }]));
        await page.click('.pipeline-stage-report');
        await page.waitFor(`window.__logUrls.length > 0`);
        const url = await page.eval(`window.__logUrls[0]`);
        assert.match(url, /\/api\/pipeline-run\/9\/stage\/4\/log/);
    });

    test('日志弹窗：测试结果条和失败用例列表，截断时提示其余见日志；内容按文本显示', async page => {
        await stubLog(page, { stepType: 'test', report: testReport({
            failedCases: [
                { suite: 'com.demo.OrderServiceTest', name: 'createOrder', message: 'expected:<200> but was:<500>' },
                { suite: XSS, name: XSS, message: XSS }
            ],
            truncated: true
        }) });
        await openLog(page);
        await page.waitFor(`!!document.querySelector('#pipelineStageLogReport .stage-report')`);
        const r = await page.eval(`(() => {
            const box = document.querySelector('#pipelineStageLogReport');
            const items = Array.from(box.querySelectorAll('.stage-report-case'));
            return {
                text: box.textContent.replace(/\\s+/g, ' '),
                cases: items.map(li => li.textContent.replace(/\\s+/g, ' ').trim()),
                imgs: box.querySelectorAll('img').length,
                details: !!box.querySelector('details'),
                open: box.querySelector('details') && box.querySelector('details').open,
                beforeLog: !!(box.compareDocumentPosition(document.getElementById('pipelineStageLogBox')) & Node.DOCUMENT_POSITION_FOLLOWING),
                xss: window.__xss === undefined ? null : window.__xss
            };
        })()`);
        assert.match(r.text, /通过\s*125/);
        assert.match(r.text, /失败\s*2/);
        assert.match(r.text, /跳过\s*3/);
        assert.match(r.text, /其余失败见日志/);
        assert.strictEqual(r.cases.length, 2);
        assert.match(r.cases[0], /OrderServiceTest/);
        assert.match(r.cases[0], /createOrder/);
        assert.match(r.cases[0], /expected:<200> but was:<500>/);
        assert.ok(r.cases[1].includes(XSS));
        assert.strictEqual(r.imgs, 0);
        assert.strictEqual(r.details, true);
        assert.strictEqual(r.open, true);
        assert.strictEqual(r.beforeLog, true);
        assert.strictEqual(r.xss, null);
        assert.deepStrictEqual(page.errors(), []);
    });

    test('日志弹窗：没找到测试报告时说明只按退出码判断，不显示数字', async page => {
        await stubLog(page, { stepType: 'test', report: testReport({ total: null, passed: null, failed: null, skipped: null, files: 0, reportsMissing: true }) });
        await openLog(page);
        await page.waitFor(`!!document.querySelector('#pipelineStageLogReport .stage-report')`);
        const text = await page.eval(`document.querySelector('#pipelineStageLogReport').textContent.replace(/\\s+/g, ' ')`);
        assert.match(text, /没找到测试报告，只按退出码判断/);
        assert.doesNotMatch(text, /null/);
    });

    test('日志弹窗：代码扫描显示门禁结果和 SonarQube 链接（新窗口、noopener）', async page => {
        await stubLog(page, { stepType: 'code_scan', report: { kind: 'code_scan', gate: 'ERROR', projectKey: 'demo-order', dashboardUrl: 'https://sonar.example.com/dashboard?id=demo-order' } });
        await openLog(page);
        await page.waitFor(`!!document.querySelector('#pipelineStageLogReport .stage-report')`);
        const r = await page.eval(`(() => {
            const box = document.querySelector('#pipelineStageLogReport');
            const a = box.querySelector('a');
            return { text: box.textContent.replace(/\\s+/g, ' '), href: a && a.getAttribute('href'), target: a && a.target, rel: a && a.rel, link: a && a.textContent.trim() };
        })()`);
        assert.match(r.text, /质量门禁未通过/);
        assert.match(r.text, /demo-order/);
        assert.strictEqual(r.href, 'https://sonar.example.com/dashboard?id=demo-order');
        assert.strictEqual(r.target, '_blank');
        assert.match(r.rel, /noopener/);
        assert.match(r.rel, /noreferrer/);
        assert.strictEqual(r.link, '在 SonarQube 中查看');
    });

    test('日志弹窗：dashboardUrl 不是 http(s) 时不显示链接', async page => {
        await stubLog(page, { stepType: 'code_scan', report: { kind: 'code_scan', gate: 'OK', projectKey: 'x', dashboardUrl: 'javascript:alert(1)' } });
        await openLog(page);
        await page.waitFor(`!!document.querySelector('#pipelineStageLogReport .stage-report')`);
        const r = await page.eval(`({ links: document.querySelectorAll('#pipelineStageLogReport a').length, text: document.querySelector('#pipelineStageLogReport').textContent })`);
        assert.strictEqual(r.links, 0);
        assert.match(r.text, /质量门禁通过/);
    });

    test('日志弹窗：普通步骤（没有 report）不显示结果条', async page => {
        await stubLog(page, { stepType: 'build', report: null });
        await openLog(page);
        const r = await page.eval(`(() => { const el = document.querySelector('#pipelineStageLogReport'); return el ? el.innerHTML.trim() : ''; })()`);
        assert.strictEqual(r, '');
    });

    test('英文界面：结果文案是英文', async page => {
        await page.eval(`(setLocale('en'), true)`);
        await page.eval(renderJs([{ jobId: 1, jobNumber: 'B1', status: 'FAILED', stages: [
            stage(2, 'Unit test', 'FAILED', { stepType: 'test', report: testReport() }),
            stage(3, 'Scan', 'FAILED', { stepType: 'code_scan', report: { kind: 'code_scan', gate: 'ERROR' } })
        ] }]));
        const r = await page.eval(`Array.from(document.querySelectorAll('.pipeline-stage-report')).map(el => el.getAttribute('title') + ' | ' + el.textContent.replace(/\\s+/g, ' ').trim())`);
        assert.match(r[0], /Passed 125/);
        assert.match(r[1], /Quality gate failed/);
        assert.ok(r.every(s => !/[一-鿿]/.test(s)), JSON.stringify(r));
    });
});
