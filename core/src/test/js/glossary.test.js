'use strict';
/**
 * 术语与标点（E 组 E2）：用户显示「姓名 (用户名)」（S7），常用文案按术语表（S1～S6）。
 * 文案规范的全面检查在 scripts/dev/check-i18n.js 第 5 项（规则见 scripts/dev/copy-rules.json），这里只抽查几处关键文案。
 * fixture：fixtures/copy-i18n.html。
 */
const assert = require('node:assert');
const path = require('path');
const { suite } = require(path.join(__dirname, '..', '..', '..', '..', 'scripts', 'dev', 'frontend-test', 'suite'));

suite('术语与标点', '/__test__/core/copy-i18n.html', ({ test }) => {
    test('S7：用户显示「姓名 (用户名)」，没有姓名时只显示用户名', async page => {
        const r = await page.eval(`[formatUserDisplay('张三', 'zhangsan'), formatUserDisplay(' 张三 ', 'zhangsan'), formatUserDisplay('', 'zhangsan'), formatUserDisplay(null, 'zhangsan')]`);
        assert.deepStrictEqual(r, ['张三 (zhangsan)', '张三 (zhangsan)', 'zhangsan', 'zhangsan']);
    });

    test('S1、S3、S5：流水线任务、流水线模版、编辑', async page => {
        const r = await page.eval(`[t('pipeline.form.createTitle'), t('pipeline.form.template'), t('common.modify'), t('pipeline.list.empty')]`);
        assert.deepStrictEqual(r, ['新建流水线任务', '流水线模版', '编辑', '暂无流水线任务']);
    });

    test('工作视图右上角的按钮用短名「新建任务」（企业版另有「上线任务」，只在这一处用短名），弹窗标题和空列表提示不受影响', async page => {
        const r = await page.eval(`(() => {
            const xhr = new XMLHttpRequest();
            xhr.open('GET', '/dashboard.html', false);
            xhr.send();
            const btn = new DOMParser().parseFromString(xhr.responseText, 'text/html').getElementById('pipelineCreateBtn');
            const key = btn.getAttribute('data-i18n');
            const zh = { key, html: btn.textContent.trim(), text: t(key), title: t('pipeline.form.createTitle'), hint: t('pipeline.list.emptyHintCreate') };
            setLocale('en');
            const en = { text: t(key), title: t('pipeline.form.createTitle'), hint: t('pipeline.list.emptyHintCreate') };
            setLocale('zh');
            return { zh, en };
        })()`);
        assert.notStrictEqual(r.zh.key, 'pipeline.form.createTitle', '按钮要用自己的 key，不能和弹窗标题共用');
        assert.deepStrictEqual(r.zh, { key: r.zh.key, html: '新建任务', text: '新建任务', title: '新建流水线任务', hint: '可点击「新建任务」创建，或切换其他视图查看' });
        assert.deepStrictEqual(r.en, { text: 'New Job', title: 'New Job', hint: 'Click "New Job" to create one, or switch to another view' });
    });

    test('S8：失败原因用全角冒号', async page => {
        assert.strictEqual(await page.eval(`t('common.failedWith', { reason: 'x' })`), '操作失败：x');
    });
});
