'use strict';
/**
 * 界面改版第 ① 批：按钮禁用态（style.css）。
 * 所有按钮（主按钮、次按钮、成功、编辑、删除，含表格行内的文字按钮）禁用时统一灰底（--bg-muted）灰字（--text-4）灰边（--border），
 * 不再只降透明度——禁用的主按钮 / 绿按钮不会再像「淡紫 / 淡绿、还能点」。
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

suite('按钮禁用态', '/__test__/core/ui-tokens.html', ({ test }) => {
    test('按钮禁用态：主按钮、次按钮、成功、编辑、删除按钮（含表格行内）统一灰底灰字灰边，不透明', async page => {
        const r = await page.eval(`(() => {
            ${COLOR_HELPER}
            const ids = ['bPrimary', 'bSecondary', 'bSuccess', 'bEdit', 'bDanger', 'tdPrimary', 'tdSecondary', 'tdEdit'];
            return {
                states: ids.map(id => ({ id, bg: css(id, 'backgroundColor'), color: css(id, 'color'), border: css(id, 'borderTopColor'), opacity: css(id, 'opacity'), cursor: css(id, 'cursor') })),
                expect: { bg: color('--bg-muted'), color: color('--text-4'), border: color('--border') },
                enabledBg: css('bPrimaryOn', 'backgroundColor'), primary: color('--primary')
            };
        })()`);
        for (const s of r.states) {
            assert.deepStrictEqual({ id: s.id, bg: s.bg, color: s.color, border: s.border, opacity: s.opacity, cursor: s.cursor },
                { id: s.id, bg: r.expect.bg, color: r.expect.color, border: r.expect.border, opacity: '1', cursor: 'not-allowed' });
        }
        assert.strictEqual(r.enabledBg, r.primary, '可用的主按钮仍是品牌紫');
    });
});
