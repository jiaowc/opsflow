'use strict';
/**
 * 列表与页面样式（E 组 E4）：只读弹窗的按钮、内容溢出提示、标签页标题、搜索框宽度、工作台视图标签、
 * 英文下的节点表、侧栏源码链接、流水线模版示意图按类型显示。
 * fixture：fixtures/layout.html（真实的 i18n、core.js、utils.js、ui.js、pipeline.js、system.js、nodes.js、statistics.js 和 style.css，
 * 内容区宽度按 1440 桌面算）。
 */
const assert = require('node:assert');
const path = require('path');
const { suite } = require(path.join(__dirname, '..', '..', '..', '..', 'scripts', 'dev', 'frontend-test', 'suite'));

/** 10 个阶段的最近构建（排查时工作视图里看到的情况） */
const JOB = {
    id: 7, latestBuildId: 7, status: 'SUCCESS',
    latestStages: ['拉取代码', '编译', '单元测试', '构建镜像', '推送镜像', '更新配置', '开始部署', '检查状态', '冒烟测试', '通知']
        .map((name, i) => ({ id: String(i + 1), name, status: 'SUCCESS', durationText: '3s' }))
};

/** 接近实际的节点数据：名称、标签、SSH 地址都不短 */
const NODES = [
    { id: 1, name: 'shared-build-node-01', nodeType: 'build', label: 'build,docker,java', host: '198.51.100.145', port: 2222, workDir: '/data/opsflow/workspace/build', authType: 'private_key', status: 1, hostKeyFingerprint: 'SHA256:abc' },
    { id: 2, name: 'shared-deploy-node-02', nodeType: 'deploy', label: 'deploy,k8s', host: '198.51.100.146', port: 22, workDir: '/data/opsflow/workspace/deploy', authType: 'password', status: 0 }
];

suite('列表与页面样式', '/__test__/core/layout.html', ({ test }) => {
    test('UE-08：没有确认操作的弹窗，底部按钮叫「关闭」', async page => {
        const buttons = await page.eval(`(() => {
            showModal('详情', '<p>只读内容</p>');
            return Array.from(document.querySelectorAll('#modalContainer .modal-footer button')).map(b => b.textContent.trim());
        })()`);
        assert.deepStrictEqual(buttons, ['关闭']);
    });

    test('UE-08（回归）：有确认操作的弹窗仍是「取消」「确认」', async page => {
        const buttons = await page.eval(`(() => {
            showModal('编辑', '<form><input name="a"></form>', () => {});
            return Array.from(document.querySelectorAll('#modalContainer .modal-footer button')).map(b => b.textContent.trim());
        })()`);
        assert.deepStrictEqual(buttons, ['取消', '确认']);
    });

    test('UE-16：最近构建的阶段条放不下时右侧有渐隐提示，滚到底后去掉', async page => {
        const state = await page.eval(`(async () => {
            const box = document.getElementById('box');
            box.innerHTML = renderMiniStagesForJob(${JSON.stringify(JOB)});
            bindOverflowHints(box);
            const el = box.querySelector('.pipeline-mini-stages');
            const before = el.classList.contains('has-more-end');
            const mask = getComputedStyle(el).maskImage || getComputedStyle(el).webkitMaskImage;
            el.scrollLeft = el.scrollWidth;
            el.dispatchEvent(new Event('scroll'));
            await new Promise(r => requestAnimationFrame(() => r()));
            return { overflow: el.scrollWidth > el.clientWidth, before, mask: mask !== 'none', after: el.classList.contains('has-more-end') };
        })()`);
        assert.deepStrictEqual(state, { overflow: true, before: true, mask: true, after: false });
    });

    test('UE-16：放得下时没有渐隐', async page => {
        const has = await page.eval(`(() => {
            const box = document.getElementById('box');
            box.style.width = '1100px';
            box.innerHTML = renderMiniStagesForJob(${JSON.stringify({ ...JOB, latestStages: JOB.latestStages.slice(0, 2) })});
            bindOverflowHints(box);
            return box.querySelector('.pipeline-mini-stages').classList.contains('has-more-end');
        })()`);
        assert.strictEqual(has, false);
    });

    test('UE-23：流水线模版示意图按类型只显示相关的段', async page => {
        const segs = await page.eval(`(() => {
            const count = type => {
                const box = document.createElement('div');
                box.innerHTML = formatPipelineFlowHtml('b1', 'd1', ['拉代码'], ['部署'], type);
                return [!!box.querySelector('.pipeline-flow-ci'), !!box.querySelector('.pipeline-flow-cd')];
            };
            return { ci: count('ci'), cd: count('cd'), cicd: count('cicd'), legacy: count(undefined) };
        })()`);
        assert.deepStrictEqual(segs, { ci: [true, false], cd: [false, true], cicd: [true, true], legacy: [true, true] });
    });

    test('UE-23：示意图放不下时同样有渐隐提示', async page => {
        const has = await page.eval(`(() => {
            const box = document.getElementById('box');
            box.innerHTML = '<table class="data-table" style="width:300px"><tr><td class="pipeline-flow-cell">'
                + formatPipelineFlowHtml('build-node-01', 'deploy-node-01', ['拉取代码', '编译', '单元测试', '构建镜像'], ['更新配置', '开始部署', '检查状态'], 'cicd')
                + '</td></tr></table>';
            bindOverflowHints(box);
            return box.querySelector('.pipeline-flow').classList.contains('has-more-end');
        })()`);
        assert.strictEqual(has, true);
    });

    test('UE-17：整页刷新文案时不把标题改回「控制台」', async page => {
        const title = await page.eval(`(() => {
            document.body.classList.add('dashboard-page');
            document.title = '服务管理 - OPSFLOW';
            applyI18n(document);
            return document.title;
        })()`);
        assert.strictEqual(title, '服务管理 - OPSFLOW');
    });

    test('UE-17：dashboard.html 默认标题不写「控制台」，首屏脚本按路由的 titleKey 设标题', async page => {
        const src = await page.eval(`(() => {
            const xhr = new XMLHttpRequest();
            xhr.open('GET', '/dashboard.html', false);
            xhr.send();
            const doc = new DOMParser().parseFromString(xhr.responseText, 'text/html');
            const inline = Array.from(doc.querySelectorAll('head script:not([src])')).map(s => s.textContent).join('\\n');
            return { title: doc.title, usesTitleKey: /match\\.titleKey/.test(inline) && /document\\.title/.test(inline) };
        })()`);
        assert.deepStrictEqual(src, { title: 'OpsFlow', usesTitleKey: true });
    });

    test('UE-21：上线任务、审计页的搜索框和其他列表一样宽（240px）', async page => {
        const widths = await page.eval(`['searchA', 'searchB'].map(id => getComputedStyle(document.getElementById(id)).width)`);
        assert.deepStrictEqual(widths, ['240px', '240px']);
    });

    test('UE-25：视图名和环境名相同时只显示一次', async page => {
        const chips = await page.eval(`(() => {
            renderOverviewViews([{ id: 1, name: 'dev', envName: 'dev' }, { id: 2, name: '后端', envName: 'test' }]);
            return Array.from(document.querySelectorAll('.overview-view-chip')).map(b => b.textContent.replace(/\\s+/g, ' ').trim());
        })()`);
        assert.deepStrictEqual(chips, ['dev', '后端 test']);
    });

    test('UF-27：英文界面下节点表不横向溢出，「状态」列不被固定的操作列盖住', async page => {
        const size = await page.eval(`(() => {
            currentUser = { authenticated: true, permissions: ['*'] };
            setLocale('en');
            renderNodeList(${JSON.stringify(NODES)});
            const box = document.getElementById('nodesTable');
            return { scroll: box.scrollWidth, client: box.clientWidth };
        })()`);
        assert.ok(size.scroll <= size.client, JSON.stringify(size));
    });

    test('UF-29：侧栏「源码」链接不折行', async page => {
        const ws = await page.eval(`getComputedStyle(document.querySelector('#appSourceNotice a')).whiteSpace`);
        assert.strictEqual(ws, 'nowrap');
    });
});
