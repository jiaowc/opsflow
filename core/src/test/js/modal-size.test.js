'use strict';
/**
 * 通用弹窗宽度分档（core.js 的 showModal options.size）：
 * - sm 520 / md 640 / ml 720 / lg 800 / xl 1100 / full 1180，窄窗口下不超过视口（sm～lg 90vw，xl、full 95vw）；
 * - 不传 size、传未知值：宽度保持 800（与改前一致，扩展里写的弹窗不受影响）；
 * - 兼容旧写法：第 4 个参数直接传 'small' / 'medium' / 'large' 字符串，或 options.size 写别名；
 * - 传 size 不影响 onLocaleChange。
 * fixture：fixtures/modal.html（真实的 i18n.js、core.js、ui.js、style.css），测试浏览器窗口 1280 宽。
 */
const assert = require('node:assert');
const path = require('path');
const { suite } = require(path.join(__dirname, '..', '..', '..', '..', 'scripts', 'dev', 'frontend-test', 'suite'));

/** 打开弹窗，返回弹窗宽度、视口宽度和 class；optionsSrc 是 showModal 第 4 个参数的 JS 源码 */
function open(page, optionsSrc) {
    return page.eval(`(() => {
        showModal('标题', '<p>内容</p>', () => {}${optionsSrc === undefined ? '' : ', ' + optionsSrc});
        const modal = document.querySelector('#modalContainer .modal');
        return {
            width: Math.round(modal.getBoundingClientRect().width),
            viewport: window.innerWidth,
            className: modal.className
        };
    })()`);
}

const capped = (px, viewport, ratio) => Math.round(Math.min(px, viewport * ratio));

suite('通用弹窗：宽度分档', '/__test__/core/modal.html', ({ test }) => {
    test('不传 size：宽度保持 800（与改前一致）', async page => {
        const s = await open(page);
        assert.strictEqual(s.width, capped(800, s.viewport, 0.9));
        const withOptions = await open(page, '{ onLocaleChange: () => {} }');
        assert.strictEqual(withOptions.width, s.width);
    });

    test('sm 520 / md 640 / ml 720 / lg 800 / xl 1100 / full 1180', async page => {
        const sizes = { sm: [520, 0.9], md: [640, 0.9], ml: [720, 0.9], lg: [800, 0.9], xl: [1100, 0.95], full: [1180, 0.95] };
        for (const [size, [px, ratio]] of Object.entries(sizes)) {
            const s = await open(page, `{ size: '${size}' }`);
            assert.strictEqual(s.width, capped(px, s.viewport, ratio), size + ' 档宽度');
            assert.ok(s.className.split(/\s+/).includes('modal-' + size), size + ' 档应带 modal-' + size + ' 类：' + s.className);
        }
    });

    test("旧写法：第 4 个参数直接传 'medium' 等字符串，或 size 写别名，都按对应档位", async page => {
        assert.strictEqual((await open(page, "'medium'")).width, 640);
        assert.strictEqual((await open(page, "'small'")).width, 520);
        assert.strictEqual((await open(page, "{ size: 'medium' }")).width, 640);
        const large = await open(page, "'large'");
        assert.strictEqual(large.width, capped(800, large.viewport, 0.9));
    });

    test('未知 size：不加档位类，宽度保持 800', async page => {
        for (const src of ["{ size: 'huge' }", "'whatever'", '{ size: 42 }', 'null']) {
            const s = await open(page, src);
            assert.strictEqual(s.width, capped(800, s.viewport, 0.9), src);
            assert.ok(!/\bmodal-(sm|md|ml|lg|xl|full)\b/.test(s.className), src + ' 不应带档位类：' + s.className);
        }
    });

    test('传了 size，切换语言时 onLocaleChange 仍会调用', async page => {
        const called = await page.eval(`(() => {
            window.__redraw = 0;
            showModal('标题', '<p>x</p>', null, { size: 'md', onLocaleChange: () => { window.__redraw++; } });
            setLocale('en');
            return window.__redraw;
        })()`);
        assert.ok(called >= 1, 'onLocaleChange 应被调用');
    });
});
