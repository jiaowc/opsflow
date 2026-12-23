'use strict';
/**
 * 工作视图任务列表的列宽：
 * - 「服务」列收到内容宽度，不固定留白，省下的宽度给「最近构建」
 * - 超长服务名单行省略，完整名字在 title 里；上限随屏幕变宽而变大
 * - 拖动手柄列只占手柄需要的宽度，其他列的规则不受影响
 * - 「分支 / Tag」下拉框按当前分支名的长度显示，常见长度不截断，超长时截断、完整名字在 title 里，上限随屏幕变宽；
 *   分支列表加载前后（哪怕列表里有超长的分支）列宽不变
 * - 1280 / 1440 / 1920 宽的桌面下，表格不横向滚动，操作列都在屏内
 * 测试浏览器窗口固定 1280 宽，这里把 fixtures/layout.html（真实脚本和 style.css）放进对应宽度的同源 iframe，
 * iframe 里的 vw 就是该宽度；内容区按 dashboard.html 的布局扣掉侧栏和左右内边距。
 */
const assert = require('node:assert');
const path = require('path');
const { suite } = require(path.join(__dirname, '..', '..', '..', '..', 'scripts', 'dev', 'frontend-test', 'suite'));

const FIXTURE = '/__test__/core/layout.html';
const WIDTHS = [1280, 1440, 1920];
const REPO = 'https://gitlab.example.com/shop/order-service.git';
const LONG = 'enterprise-customer-relationship-management-notification-gateway-service';
const STAGES = ['清理空间', '拉取代码', 'RuoYi 后端构建（多模块）', 'RuoYi 后端镜像制作（JRE 8）', '上传镜像', 'service 渲染模版', 'deployment 渲染模版', '部署'];

const job = (id, serviceName) => ({ id, serviceId: id, envId: 5, pipelineTemplateId: 8, taskName: serviceName, serviceName,
    envName: 'dev', branch: 'springboot2', gitType: 'branch', gitRepo: REPO, creatorName: 'admin',
    editable: true, deletable: true, operable: true, building: false, lastBuildNumber: 1, lastBuildStatus: 'SUCCESS',
    stages: STAGES.map(name => ({ name, status: 'SUCCESS' })) });
const SHORT_JOBS = [job(1, 'ruoyi-ui'), job(2, 'ruoyi-gateway')];
const LONG_JOBS = [job(1, 'ruoyi-ui'), job(2, LONG)];
const LONG_REF = 'feature/enterprise-customer-relationship-management-notification-gateway';
const withRef = (...refs) => refs.map((branch, i) => Object.assign(job(i + 1, 'ruoyi-ui'), { branch }));

/**
 * 在 width 宽的 iframe 里渲染任务列表，量各列宽度、服务名、分支下拉和操作列。
 * refs：分支接口返回的列表；不传时接口一直不返回（停在加载中）
 */
const measure = (page, width, jobs, locale, refs) => page.eval(`(async () => {
    document.querySelectorAll('iframe.probe').forEach(f => f.remove());
    const frame = document.createElement('iframe');
    frame.className = 'probe';
    frame.style.cssText = 'border:0;height:700px;width:${width}px;';
    frame.src = location.href;
    await new Promise(resolve => { frame.onload = resolve; document.body.appendChild(frame); });
    const w = frame.contentWindow;
    const d = frame.contentDocument;
    w.canPipeline = () => true;
    w.hasPermission = () => true;
    w.setLocale(${JSON.stringify(locale || 'zh')});
    const refs = ${JSON.stringify(refs || null)};
    if (refs) w.fetch = url => Promise.resolve(new w.Response(JSON.stringify(String(url).includes('/branches') ? refs : {}), { status: 200 }));
    window.__probe = { w, d };
    d.getElementById('content').style.width = 'calc(100vw - var(--sidebar-width) - 56px)';
    const box = d.createElement('div');
    d.getElementById('content').prepend(box);
    w.renderPipelineJobsTable({ items: ${JSON.stringify(jobs)}, total: ${jobs.length}, page: 1, totalPages: 1 }, box);
    await new Promise(resolve => setTimeout(resolve, 50));

    const wrap = box.querySelector('.table-container');
    const [drag, env, service, ref, stages, user, actions] = [...box.querySelectorAll('thead th')].map(th => Math.round(th.getBoundingClientRect().width * 10) / 10);
    const wrapRight = wrap.getBoundingClientRect().right;
    return {
        viewport: w.innerWidth,
        cols: { drag, env, service, ref, stages, user, actions },
        overflow: wrap.scrollWidth - wrap.clientWidth,
        actionsInside: [...box.querySelectorAll('.pipeline-col-actions')].every(c => c.getBoundingClientRect().right <= wrapRight + 0.5),
        handlesInside: [...box.querySelectorAll('.pipeline-drag-handle')].every(h => {
            const hr = h.getBoundingClientRect(), cr = h.closest('td').getBoundingClientRect();
            return hr.width > 0 && hr.left >= cr.left && hr.right <= cr.right;
        }),
        handleWidth: box.querySelector('.pipeline-drag-handle').getBoundingClientRect().width,
        refs: [...box.querySelectorAll('.pipeline-list-git-ref')].map(sel => {
            // 同样的样式、只放当前分支名、宽度放开时需要多宽
            const probe = sel.cloneNode(false);
            probe.style.cssText += ';position:static;width:auto;min-width:0;max-width:none;';
            probe.append(new w.Option(sel.value || sel.dataset.currentBranch));
            d.body.append(probe);
            const natural = probe.getBoundingClientRect().width;
            probe.remove();
            return { value: sel.value, text: sel.selectedOptions[0].textContent, title: sel.title, width: sel.getBoundingClientRect().width, natural };
        }),
        links: [...box.querySelectorAll('.pipeline-service-link')].map(a => {
            const cs = w.getComputedStyle(a.closest('td'));
            const range = d.createRange();
            range.selectNodeContents(a);
            return {
                text: a.textContent.trim(),
                title: a.title,
                textWidth: range.getBoundingClientRect().width,
                padding: parseFloat(cs.paddingLeft) + parseFloat(cs.paddingRight),
                clipped: a.scrollWidth > a.clientWidth,
                ellipsis: w.getComputedStyle(a).textOverflow,
                lines: Math.round(a.getBoundingClientRect().height / parseFloat(w.getComputedStyle(a).lineHeight) || 1)
            };
        })
    };
})()`);

suite('工作视图列表：列宽按内容和屏幕自适应', FIXTURE, ({ test }) => {
    for (const width of WIDTHS) {
        test(`${width} 宽、短服务名：服务列贴合最长的名字，不留固定空白，名字不截断`, async page => {
            const r = await measure(page, width, SHORT_JOBS);
            assert.strictEqual(r.viewport, width);
            const content = Math.max(...r.links.map(l => l.textWidth + l.padding));
            assert.ok(Math.abs(r.cols.service - content) <= 2, `服务列 ${r.cols.service}，内容 ${content}`);
            assert.ok(r.links.every(l => !l.clipped), JSON.stringify(r.links));
        });

        test(`${width} 宽、超长服务名：单行省略，完整名字在 title 里`, async page => {
            const r = await measure(page, width, LONG_JOBS);
            const long = r.links[1];
            assert.strictEqual(long.text, LONG);
            assert.ok(long.clipped, '应被截断：' + JSON.stringify(long));
            assert.strictEqual(long.ellipsis, 'ellipsis');
            assert.strictEqual(long.lines, 1);
            assert.ok(long.title.includes(LONG), 'title 应有完整服务名：' + long.title);
            assert.ok(long.title.includes(REPO), 'title 仍有仓库地址：' + long.title);
        });

        test(`${width} 宽：短名字、超长名字（中英文界面）都不横向滚动，操作列在屏内`, async page => {
            for (const locale of ['zh', 'en']) {
                for (const jobs of [SHORT_JOBS, LONG_JOBS]) {
                    const r = await measure(page, width, jobs, locale);
                    assert.ok(r.overflow <= 0 && r.actionsInside, JSON.stringify({ locale, overflow: r.overflow, cols: r.cols }));
                }
            }
        });
    }

    test('超长服务名的列宽上限随屏幕变宽而变大', async page => {
        const widths = [];
        for (const width of WIDTHS) widths.push((await measure(page, width, LONG_JOBS)).cols.service);
        assert.ok(widths[0] < widths[1] && widths[1] < widths[2], widths.join(' / '));
    });

    test('拖动手柄列只占手柄需要的宽度，手柄完整显示', async page => {
        for (const width of WIDTHS) {
            const r = await measure(page, width, SHORT_JOBS);
            assert.ok(r.handlesInside, '手柄超出单元格');
            assert.ok(r.cols.drag <= r.handleWidth + 20, `手柄列 ${r.cols.drag}，手柄 ${r.handleWidth}`);
        }
    });

    for (const width of WIDTHS) {
        test(`${width} 宽：master、springboot2、release/1.4 这类常见分支名完整显示，分支列不多留空白`, async page => {
            for (const branch of ['master', 'springboot2', 'release/1.4']) {
                const r = await measure(page, width, withRef(branch), 'zh', [branch, LONG_REF]);
                const ref = r.refs[0];
                assert.strictEqual(ref.value, branch);
                assert.ok(ref.width >= ref.natural - 0.5, `${branch} 放不下：` + JSON.stringify(ref));
                assert.ok(ref.width <= Math.max(100, ref.natural) + 8, `${branch} 留白过多：` + JSON.stringify(ref));
                assert.strictEqual(ref.title, branch);
            }
        });

        test(`${width} 宽：超长分支名（中英文界面）截断、title 有全名，不横向滚动，操作列在屏内`, async page => {
            for (const locale of ['zh', 'en']) {
                const jobs = withRef(LONG_REF, 'master').map(j => Object.assign(j, { serviceName: LONG }));
                const r = await measure(page, width, jobs, locale, ['master', LONG_REF]);
                assert.ok(r.refs[0].width < r.refs[0].natural, JSON.stringify(r.refs[0]));
                assert.strictEqual(r.refs[0].title, LONG_REF);
                assert.ok(r.overflow <= 0 && r.actionsInside, JSON.stringify({ locale, overflow: r.overflow, cols: r.cols }));
            }
        });
    }

    test('超长分支名的宽度上限随屏幕变宽而变大', async page => {
        const widths = [];
        for (const width of WIDTHS) widths.push((await measure(page, width, withRef(LONG_REF), 'zh', [LONG_REF])).cols.ref);
        assert.ok(widths[0] < widths[1] && widths[1] < widths[2], widths.join(' / '));
    });

    test('分支列表加载前后列宽不变（列表里有超长分支、当前分支已不存在时也一样）', async page => {
        const jobs = withRef('springboot2', 'master');
        const loading = await measure(page, 1440, jobs);
        assert.strictEqual(loading.refs[0].text, '加载中...');
        for (const refs of [['master', 'springboot2', LONG_REF], ['master', LONG_REF], []]) {
            const loaded = await measure(page, 1440, jobs, 'zh', refs);
            assert.deepStrictEqual(loaded.cols, loading.cols, JSON.stringify(refs));
        }
        const missing = await measure(page, 1440, jobs, 'zh', ['master']);
        assert.strictEqual(missing.refs[0].title, 'springboot2（已不存在）');
    });

    test('切换分支：宽度和 title 跟着新分支变；保存失败恢复成原分支的', async page => {
        const before = await measure(page, 1440, withRef('master'), 'zh', ['master', 'release/2026.12-hotfix']);
        const change = ok => page.eval(`(async () => {
            const { w, d } = window.__probe;
            w.notify = () => {};
            w.fetch = () => Promise.resolve(new w.Response('{}', { status: ${ok ? 200 : 500} }));
            const sel = d.querySelector('.pipeline-list-git-ref');
            sel.value = 'release/2026.12-hotfix';
            await w.onPipelineListGitRefChange(sel);
            return { value: sel.value, title: sel.title, width: sel.getBoundingClientRect().width };
        })()`);
        assert.deepStrictEqual(await change(false), { value: 'master', title: 'master', width: before.refs[0].width });
        const saved = await change(true);
        assert.strictEqual(saved.title, 'release/2026.12-hotfix');
        assert.ok(saved.width > before.refs[0].width, JSON.stringify(saved));
    });

    test('上线任务触发的任务（固定 Tag）：超长 Tag 截断不溢出到下一列，title 有全名和原来的说明', async page => {
        const r = await measure(page, 1280, withRef(LONG_REF).map(j => Object.assign(j, { managedJob: true })));
        assert.ok(r.overflow <= 0 && r.actionsInside, JSON.stringify(r.cols));
        const info = await page.eval(`(() => {
            const td = window.__probe.d.querySelector('.pipeline-git-ref-cell');
            const tag = td.querySelector('span');
            return { title: td.title, inside: tag.getBoundingClientRect().right <= td.getBoundingClientRect().right, hint: window.__probe.w.t('pipeline.ref.fixedHint') };
        })()`);
        assert.ok(info.inside, 'Tag 超出单元格');
        assert.strictEqual(info.title, LONG_REF + '\n' + info.hint);
    });
});
