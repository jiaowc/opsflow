'use strict';
/**
 * 登录页提示与状态（界面改版第 ④ 批）：
 * - 公共提示组件 showLoginNotice / clearLoginNotice：#errorMsg、#twoFactorError 都走它，按性质分色
 *   （会话过期、待验证过期 info；锁定 warning；密码错误、禁用、单点登录失败、网络错误 danger），
 *   danger / warning 用 role="alert"，info 用 role="status" + aria-live="polite"；文字一律 textContent。
 * - 后端 code=bad_credentials 时两个输入框标红（aria-invalid），清空密码并聚焦，用户一输入就去掉；锁定、禁用不标红。
 * - 提交中按钮显示「登录中…」，结束后恢复。
 * - 提示位置在密码框和登录按钮之间（不是表单的直接子节点，企业版单点登录按钮仍插在表单末尾）。
 * - 左栏主视觉：横向阶段条（复用第 ② 批 pipeline-stage-seg），段宽按示例耗时，进行中一段呼吸，reduced-motion 下不动；
 *   颜色介于最初淡色和 116cef3 实色之间：成功 --success，进行中 --info 与白（--bg-card）75% 混合。
 * 页面：真实的 /index.html（i18n.js、login.js、style.css），接口用页面里替换的 fetch 桩。
 */
const assert = require('node:assert');
const path = require('path');
const { suite } = require(path.join(__dirname, '..', '..', '..', '..', 'scripts', 'dev', 'frontend-test', 'suite'));

/** 换掉 fetch：/api/auth/login 按 reply 返回（'hang' 一直挂起、'network' 抛错），其余 404 */
function stubLogin(reply) {
    return `(() => {
        window.__requests = [];
        window.__releaseLogin = null;
        window.fetch = (url) => {
            window.__requests.push(String(url));
            if (url === '/api/auth/login') {
                const reply = ${JSON.stringify(reply)};
                if (reply === 'network') return Promise.reject(new TypeError('Failed to fetch'));
                if (reply === 'hang') return new Promise(resolve => {
                    window.__releaseLogin = body => resolve(new Response(JSON.stringify(body)));
                });
                return Promise.resolve(new Response(JSON.stringify(reply)));
            }
            return Promise.resolve(new Response('{}', { status: 404 }));
        };
        return true;
    })()`;
}

/** 切到英文执行，结束后切回中文（语言存在 localStorage，不切回会影响后面的用例） */
async function withEnglish(page, fn) {
    await page.eval(`(setLocale('en'), true)`);
    try {
        await fn();
    } finally {
        await page.eval(`(setLocale('zh'), true)`);
    }
}

const submitLogin = `(() => {
    document.getElementById('username').value = 'alice';
    document.getElementById('password').value = 'not-a-real-password';
    document.getElementById('loginForm').requestSubmit();
    return true;
})()`;

const noticeState = id => `(() => {
    const el = document.getElementById(${JSON.stringify(id)});
    return {
        text: el.textContent,
        notice: el.classList.contains('login-notice'),
        danger: el.classList.contains('is-danger'),
        warning: el.classList.contains('is-warning'),
        info: el.classList.contains('is-info'),
        role: el.getAttribute('role'),
        live: el.getAttribute('aria-live'),
        children: el.children.length,
        height: el.getBoundingClientRect().height
    };
})()`;

const fieldState = `(() => ({
    user: document.getElementById('username').getAttribute('aria-invalid'),
    pass: document.getElementById('password').getAttribute('aria-invalid'),
    passValue: document.getElementById('password').value,
    focused: document.activeElement && document.activeElement.id
}))()`;

suite('登录页：提示组件与分色', '/index.html', ({ test }) => {
    test('密码错误：危险色提示 role=alert，两个输入框标红，密码清空并聚焦；一输入就去掉标红', async page => {
        await page.eval(stubLogin({ success: false, code: 'bad_credentials', message: '用户名或密码错误' }));
        await page.eval(submitLogin);
        await page.waitFor(`document.getElementById('errorMsg').textContent === '用户名或密码错误'`);
        const n = await page.eval(noticeState('errorMsg'));
        assert.deepStrictEqual([n.notice, n.danger, n.warning, n.info, n.role], [true, true, false, false, 'alert']);
        assert.ok(n.height > 0, '有提示时占位可见');
        const f = await page.eval(fieldState);
        assert.deepStrictEqual(f, { user: 'true', pass: 'true', passValue: '', focused: 'password' });
        // 输入框边框有 0.3s 过渡：等过渡结束后再比颜色
        const danger = await page.eval(`(() => { const s = document.createElement('span'); s.style.color = 'var(--danger)'; document.body.appendChild(s);
            const c = getComputedStyle(s).color; s.remove(); return c; })()`);
        await page.waitFor(`['username', 'password'].every(id =>
            getComputedStyle(document.getElementById(id)).borderTopColor === ${JSON.stringify(danger)})`);

        await page.type('x');
        const after = await page.eval(fieldState);
        assert.strictEqual(after.user, null);
        assert.strictEqual(after.pass, null);
        assert.deepStrictEqual(page.errors(), []);
    });

    test('账号锁定（code=locked）：琥珀色 warning，输入框不标红', async page => {
        await page.eval(stubLogin({ success: false, code: 'locked', message: '登录失败次数过多，请 15 分钟后再试' }));
        await page.eval(submitLogin);
        await page.waitFor(`document.getElementById('errorMsg').textContent !== ''`);
        const n = await page.eval(noticeState('errorMsg'));
        assert.deepStrictEqual([n.text, n.warning, n.danger, n.role], ['登录失败次数过多，请 15 分钟后再试', true, false, 'alert']);
        const f = await page.eval(fieldState);
        assert.strictEqual(f.user, null);
        assert.strictEqual(f.pass, null);
    });

    test('用户已禁用（code=disabled）：danger，输入框不标红', async page => {
        await page.eval(stubLogin({ success: false, code: 'disabled', message: '用户已禁用' }));
        await page.eval(submitLogin);
        await page.waitFor(`document.getElementById('errorMsg').textContent === '用户已禁用'`);
        const n = await page.eval(noticeState('errorMsg'));
        assert.deepStrictEqual([n.danger, n.warning], [true, false]);
        const f = await page.eval(fieldState);
        assert.strictEqual(f.user, null);
        assert.strictEqual(f.pass, null);
    });

    test('旧后端不带 code：按 danger 显示，不标红输入框', async page => {
        await page.eval(stubLogin({ success: false, message: '用户名或密码错误' }));
        await page.eval(submitLogin);
        await page.waitFor(`document.getElementById('errorMsg').textContent === '用户名或密码错误'`);
        const n = await page.eval(noticeState('errorMsg'));
        assert.strictEqual(n.danger, true);
        assert.strictEqual((await page.eval(fieldState)).pass, null);
    });

    test('网络错误：danger，文案为 login.retry', async page => {
        await page.eval(stubLogin('network'));
        await page.eval(submitLogin);
        await page.waitFor(`document.getElementById('errorMsg').textContent !== ''`);
        const n = await page.eval(noticeState('errorMsg'));
        assert.strictEqual(n.text, await page.eval(`t('login.retry')`));
        assert.strictEqual(n.danger, true);
    });

    test('提示文字只当文本：带标签的 message 不执行、不生成元素', async page => {
        await page.eval(stubLogin({ success: false, code: 'bad_credentials', message: '<img src=x onerror="window.__xss=1"><script>window.__xss=2</script>' }));
        await page.eval(submitLogin);
        await page.waitFor(`document.getElementById('errorMsg').textContent.indexOf('<img') === 0`);
        const n = await page.eval(noticeState('errorMsg'));
        assert.strictEqual(n.children, 0);
        assert.strictEqual(await page.eval(`window.__xss === undefined`), true);
    });

    test('没有提示时不占位；再次提交时先清掉上一次的提示和分色', async page => {
        const empty = await page.eval(noticeState('errorMsg'));
        assert.strictEqual(empty.text, '');
        assert.strictEqual(empty.height, 0, '空提示不留空白');
        await page.eval(stubLogin({ success: false, code: 'locked', message: '登录失败次数过多，请 15 分钟后再试' }));
        await page.eval(submitLogin);
        await page.waitFor(`document.getElementById('errorMsg').classList.contains('is-warning')`);
        await page.eval(stubLogin('hang'));
        await page.eval(submitLogin);
        await page.waitFor(`window.__releaseLogin !== null`);
        const n = await page.eval(noticeState('errorMsg'));
        assert.deepStrictEqual([n.text, n.warning, n.danger, n.info, n.height], ['', false, false, false, 0]);
    });

    test('提示在密码框和登录按钮之间，且不是表单的直接子节点（企业版单点登录按钮仍在表单末尾）', async page => {
        const r = await page.eval(`(() => {
            const msg = document.getElementById('errorMsg');
            const pass = document.getElementById('password');
            const btn = document.querySelector('#loginForm .btn-login');
            return {
                afterPassword: !!(pass.compareDocumentPosition(msg) & Node.DOCUMENT_POSITION_FOLLOWING),
                beforeButton: !!(msg.compareDocumentPosition(btn) & Node.DOCUMENT_POSITION_FOLLOWING),
                directChild: msg.parentNode === document.getElementById('loginForm'),
                twoFactorBeforeVerify: !!(document.getElementById('twoFactorError')
                    .compareDocumentPosition(document.getElementById('twoFactorSubmit')) & Node.DOCUMENT_POSITION_FOLLOWING)
            };
        })()`);
        assert.deepStrictEqual(r, { afterPassword: true, beforeButton: true, directChild: false, twoFactorBeforeVerify: true });
    });
});

suite('登录页：会话过期提示为 info', '/index.html?reason=expired&next=%2Fpipeline', ({ test }) => {
    test('蓝色 info，role=status + aria-live=polite，输入框不标红', async page => {
        await page.waitFor(`document.getElementById('errorMsg').textContent !== ''`);
        const n = await page.eval(noticeState('errorMsg'));
        assert.strictEqual(n.text, await page.eval(`t('login.sessionExpired')`));
        assert.deepStrictEqual([n.info, n.danger, n.warning, n.role, n.live], [true, false, false, 'status', 'polite']);
        const f = await page.eval(fieldState);
        assert.strictEqual(f.user, null);
        assert.strictEqual(f.pass, null);
    });
});

suite('登录页：提交中', '/index.html', ({ test }) => {
    test('请求进行中按钮显示「登录中…」，结束后恢复「登录」', async page => {
        await page.eval(stubLogin('hang'));
        await page.eval(submitLogin);
        await page.waitFor(`window.__releaseLogin !== null`);
        const btn = `document.querySelector('#loginForm .btn-login')`;
        assert.strictEqual(await page.eval(`${btn}.textContent`), '登录中…');
        assert.strictEqual(await page.eval(`${btn}.disabled`), true);
        await page.eval(`(window.__releaseLogin({ success: false, code: 'bad_credentials', message: '用户名或密码错误' }), true)`);
        await page.waitFor(`!${btn}.disabled`);
        assert.strictEqual(await page.eval(`${btn}.textContent`), '登录');
    });

    test('英文界面：Signing in… 结束后恢复 Sign in', async page => {
        await withEnglish(page, async () => {
            await page.eval(stubLogin('hang'));
            await page.eval(submitLogin);
            await page.waitFor(`window.__releaseLogin !== null`);
            const btn = `document.querySelector('#loginForm .btn-login')`;
            assert.strictEqual(await page.eval(`${btn}.textContent`), 'Signing in…');
            await page.eval(`(window.__releaseLogin({ success: false, message: 'x' }), true)`);
            await page.waitFor(`!${btn}.disabled`);
            assert.strictEqual(await page.eval(`${btn}.textContent`), 'Sign in');
        });
    });
});

suite('登录页：两步验证出错用同一个提示组件', '/index.html', ({ test }) => {
    test('空提交和动态码错误都是 danger 提示', async page => {
        await page.eval(`(showTwoFactorStep('alice'), true)`);
        await page.eval(`(document.getElementById('twoFactorForm').requestSubmit(), true)`);
        let n = await page.eval(noticeState('twoFactorError'));
        assert.strictEqual(n.text, await page.eval(`t('login.twoFactor.empty')`));
        assert.deepStrictEqual([n.notice, n.danger, n.role], [true, true, 'alert']);

        await page.eval(`(() => {
            window.fetch = () => Promise.resolve(new Response(JSON.stringify({ success: false, code: 'two_factor.code_invalid', remainingAttempts: 3 })));
            document.getElementById('twoFactorCode').value = '123456';
            document.getElementById('twoFactorForm').requestSubmit();
            return true;
        })()`);
        const expected = await page.eval(`t('twoFactor.err.codeInvalid', { n: 3 })`);
        await page.waitFor(`document.getElementById('twoFactorError').textContent === ${JSON.stringify(expected)}`);
        n = await page.eval(noticeState('twoFactorError'));
        assert.deepStrictEqual([n.danger, n.role], [true, 'alert']);
    });

    test('待验证状态过期回到账号密码表单：info 提示', async page => {
        await page.eval(`(() => {
            window.fetch = (url) => Promise.resolve(new Response(JSON.stringify(
                url === '/api/auth/two-factor/verify' ? { success: false, code: 'two_factor.expired', message: 'x' } : {})));
            showTwoFactorStep('alice');
            document.getElementById('twoFactorCode').value = '123456';
            document.getElementById('twoFactorForm').requestSubmit();
            return true;
        })()`);
        await page.waitFor(`!document.getElementById('loginForm').hidden && document.getElementById('errorMsg').textContent !== ''`);
        const n = await page.eval(noticeState('errorMsg'));
        assert.strictEqual(n.text, await page.eval(`t('twoFactor.err.expired')`));
        assert.deepStrictEqual([n.info, n.danger], [true, false]);
    });
});

suite('登录页：左栏阶段条', '/index.html', ({ test }) => {
    test('4 段，段宽按示例耗时（4s / 1m 12s / 18s），最后一段进行中，段下方有阶段名和耗时', async page => {
        const r = await page.eval(`(() => {
            const bar = document.querySelector('.login-brand .login-stage-bar');
            if (!bar) return null;
            const segs = Array.from(bar.querySelectorAll('.pipeline-stage-seg'));
            return {
                hidden: bar.closest('[aria-hidden="true"]') !== null,
                count: segs.length,
                grow: segs.map(s => getComputedStyle(s).flexGrow),
                widths: segs.map(s => s.getBoundingClientRect().width),
                classes: segs.map(s => ['is-success', 'is-running'].filter(c => s.classList.contains(c)).join(',')),
                labels: Array.from(document.querySelectorAll('.login-stage-legend li')).map(li => li.textContent.replace(/\\s+/g, ' ').trim())
            };
        })()`);
        assert.ok(r, '找不到 .login-stage-bar');
        assert.strictEqual(r.hidden, true, '纯装饰，读屏跳过');
        assert.strictEqual(r.count, 4);
        assert.deepStrictEqual(r.grow.slice(0, 3), ['4', '72', '18']);
        assert.deepStrictEqual(r.classes, ['is-success', 'is-success', 'is-success', 'is-running']);
        assert.ok(r.widths[1] > r.widths[2] && r.widths[2] > r.widths[0], '构建镜像最宽、拉取代码最窄：' + r.widths);
        assert.deepStrictEqual(r.labels, ['拉取代码 4s', '构建镜像 1m 12s', '推送仓库 18s', '部署到测试环境 进行中']);
    });

    test('段颜色介于最初淡色和 116cef3 实色之间：成功 = --success，进行中 = --info 与 --bg-card 75% 混合；比实色浅，在左栏最浅处对比度仍 ≥ 2.5', async page => {
        const r = await page.eval(`(() => {
            const resolve = v => { const s = document.createElement('span'); s.style.color = v; document.body.appendChild(s);
                const c = getComputedStyle(s).color; s.remove(); return c; };
            // color-mix 的计算值可能是 color(srgb 0-1 …)，统一换成 0-255
            const rgb = c => { const n = c.match(/[\\d.]+/g).map(Number); return /^color\\(/.test(c) ? n.slice(0, 3).map(v => v * 255) : n.slice(0, 3); };
            const lum = c => { const [r, g, b] = rgb(c).map(v => { v /= 255; return v <= 0.03928 ? v / 12.92 : Math.pow((v + 0.055) / 1.055, 2.4); });
                return 0.2126 * r + 0.7152 * g + 0.0722 * b; };
            const contrast = (a, b) => { const [x, y] = [lum(a), lum(b)].sort((m, n) => n - m); return (x + 0.05) / (y + 0.05); };
            const segs = Array.from(document.querySelectorAll('.login-stage-bar .pipeline-stage-seg'));
            // 左栏底色取渐变最浅的一端（--sidebar-top），按最不利的情况算
            const panel = resolve('var(--sidebar-top)');
            const bgs = segs.map(s => getComputedStyle(s).backgroundColor);
            return {
                success: bgs.slice(0, 3), running: bgs[3],
                expectSuccess: resolve('var(--success)'),
                expectRunning: resolve('color-mix(in srgb, var(--info) 75%, var(--bg-card))'),
                contrast: bgs.map(c => contrast(c, panel)),
                solidContrast: [contrast(resolve('var(--success-hover)'), panel), contrast(resolve('var(--info)'), panel)]
            };
        })()`);
        assert.deepStrictEqual(r.success, [r.expectSuccess, r.expectSuccess, r.expectSuccess]);
        assert.strictEqual(r.running, r.expectRunning);
        assert.ok(r.contrast[0] < r.solidContrast[0] && r.contrast[3] < r.solidContrast[1], '应比 116cef3 的实色浅：' + JSON.stringify(r));
        assert.ok(Math.min(...r.contrast) >= 2.5, '在浅紫底上仍要看得清：' + JSON.stringify(r.contrast));
    });

    test('构建历史的阶段段样式不受影响：成功段仍是淡绿 --success-soft', async page => {
        const r = await page.eval(`(() => {
            const host = document.createElement('div');
            host.className = 'pipeline-build-stages pipeline-stage-bar';
            host.innerHTML = '<span class="pipeline-stage-seg is-success"></span><span class="pipeline-stage-seg is-running"></span>';
            document.body.appendChild(host);
            const s = document.createElement('span'); s.style.color = 'var(--success-soft)'; document.body.appendChild(s);
            const i = document.createElement('span'); i.style.color = 'var(--info-soft)'; document.body.appendChild(i);
            const out = { success: getComputedStyle(host.children[0]).backgroundColor, running: getComputedStyle(host.children[1]).backgroundColor,
                expectSuccess: getComputedStyle(s).color, expectRunning: getComputedStyle(i).color };
            host.remove(); s.remove(); i.remove();
            return out;
        })()`);
        assert.strictEqual(r.success, r.expectSuccess);
        assert.strictEqual(r.running, r.expectRunning);
    });

    test('进行中一段有呼吸动画，prefers-reduced-motion 下关闭', async page => {
        const r = await page.eval(`(() => {
            const seg = document.querySelector('.login-stage-bar .pipeline-stage-seg.is-running');
            const animation = getComputedStyle(seg).animationName;
            let reducedOff = false;
            for (const sheet of document.styleSheets) {
                let rules;
                try { rules = sheet.cssRules; } catch (e) { continue; }
                for (const rule of rules) {
                    if (rule.media && /prefers-reduced-motion:\\s*reduce/.test(rule.conditionText || rule.media.mediaText)) {
                        for (const inner of rule.cssRules) {
                            if (inner.selectorText && inner.selectorText.indexOf('login-stage-bar') >= 0
                                    && inner.style.animationName === 'none') reducedOff = true;
                            if (inner.selectorText && inner.selectorText.indexOf('login-stage-bar') >= 0
                                    && /^none/.test(inner.style.animation)) reducedOff = true;
                        }
                    }
                }
            }
            return { animation, reducedOff };
        })()`);
        assert.notStrictEqual(r.animation, 'none');
        assert.strictEqual(r.reducedOff, true, 'reduced-motion 下要关掉动画');
    });

    test('英文界面阶段名切换', async page => {
        await withEnglish(page, async () => {
            const labels = await page.eval(`Array.from(document.querySelectorAll('.login-stage-legend li')).map(li => li.textContent.replace(/\\s+/g, ' ').trim())`);
            assert.deepStrictEqual(labels, ['Check out code 4s', 'Build image 1m 12s', 'Push to registry 18s', 'Deploy to test Running']);
        });
    });
});
