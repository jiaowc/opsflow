'use strict';
/**
 * 界面改版第 ① 批：侧栏选中态（待定 3=A，style.css）。
 * 选中项白底 + 左侧 3px 品牌紫（--primary）竖条、紫字；未选中项没有竖条。
 * fixture：fixtures/ui-tokens.html（只加载真实的 style.css，结构照抄页面和模块拼出的 HTML）。
 */
const assert = require('node:assert');
const path = require('path');
const { suite } = require(path.join(__dirname, '..', '..', '..', '..', 'scripts', 'dev', 'frontend-test', 'suite'));

/** 把 CSS 变量（或任意颜色值）换算成浏览器计算后的 rgb 字符串，便于和 getComputedStyle 比较 */
const COLOR_HELPER = `
    const probe = document.createElement('span');
    document.body.appendChild(probe);
    const color = v => { probe.style.color = ''; probe.style.color = v.startsWith('--') ? getComputedStyle(document.documentElement).getPropertyValue(v).trim() : v; return getComputedStyle(probe).color; };
    const css = (id, prop, pseudo) => getComputedStyle(document.getElementById(id), pseudo || null)[prop];
`;

suite('侧栏选中态', '/__test__/core/ui-tokens.html', ({ test }) => {
    test('侧栏选中态：白底 + 左侧 3px 品牌紫竖条，字为品牌紫；未选中项没有竖条', async page => {
        const r = await page.eval(`(() => {
            ${COLOR_HELPER}
            const bar = getComputedStyle(document.getElementById('menuActive'), '::before');
            const normalBar = getComputedStyle(document.getElementById('menuNormal'), '::before');
            const active = document.getElementById('menuActive').getBoundingClientRect();
            return {
                bg: css('menuActive', 'backgroundColor'), color: css('menuActive', 'color'),
                bar: { content: bar.content, width: bar.width, bg: bar.backgroundColor, left: bar.left, position: bar.position },
                barHeight: parseFloat(bar.height), itemHeight: active.height,
                normalBar: normalBar.content,
                white: color('#fff'), primary: color('--primary')
            };
        })()`);
        assert.strictEqual(r.bg, r.white);
        assert.strictEqual(r.color, r.primary);
        assert.deepStrictEqual(r.bar, { content: '""', width: '3px', bg: r.primary, left: '0px', position: 'absolute' });
        assert.ok(r.barHeight > 0 && r.barHeight <= r.itemHeight, JSON.stringify(r));
        assert.strictEqual(r.normalBar, 'none');
    });
});
