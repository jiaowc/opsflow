'use strict';
/**
 * 页面地址带查询参数（如 /environments?id=5）和「离开前确认」：
 * - 点菜单离开带参数的地址：新增一条历史记录（浏览器后退能回到原来的视图），参数去掉
 * - 站内信、页面里的链接带参数时，切到对应页面并保留参数，由页面的加载函数按参数显示
 * - 页面区块声明 data-confirm-leave：里面的表单有未保存的改动时，点菜单、浏览器后退、关闭 / 刷新标签页前先确认；
 *   选「继续编辑」留在原地（后退时地址也回到原来的）；没声明的页面行为不变
 * fixture：fixtures/section-route.html（真实的 dashboard.html 结构、routes.js、core.js、inbox.js 等）。
 */
const assert = require('node:assert');
const path = require('path');
const { suite } = require(path.join(__dirname, '..', '..', '..', '..', 'scripts', 'dev', 'frontend-test', 'suite'));

const ACTIVE = `document.querySelector('.content-section.active').id`;
const URL_NOW = `location.pathname + location.search`;

/**
 * 线上在登录成功后才绑定菜单和链接点击；fixture 停在 checkAuth，这里手动绑定。
 * 另外拦下没被处理的链接点击（否则浏览器真的跳走，用例卡住），记在 window.__navigatedAway。
 */
async function prepare(page) {
    await page.eval(`(() => {
        bindMenuNavigation();
        window.__navigatedAway = false;
        document.addEventListener('click', e => {
            if (!e.defaultPrevented && e.target.closest && e.target.closest('a[href]')) {
                e.preventDefault();
                window.__navigatedAway = true;
            }
        });
        return true;
    })()`);
}

/** 进入环境配置页，放一个表单；guard 为 true 时区块声明 data-confirm-leave；确认框按 answer 回答并计数 */
async function openFormPage(page, { guard, answer }) {
    await prepare(page);
    await page.eval(`(() => {
        history.replaceState(null, '', '/environments');
        showSection('environments');
        const section = document.getElementById('environments-section');
        if (${guard}) section.setAttribute('data-confirm-leave', '');
        const form = document.createElement('form');
        form.id = 'leaveForm';
        form.innerHTML = '<input name="title" id="leaveInput">';
        section.appendChild(form);
        window.__asked = 0;
        window.confirmDialog = async () => { window.__asked++; return ${answer}; };
        return true;
    })()`);
    await page.click('#leaveInput');
    await page.type('abc');
}

/**
 * 收尾：去掉离开前确认的声明，否则下一个用例打开页面时浏览器会弹「离开此网站？」把用例卡住。
 * 用 guarded(page, fn) 包住用例主体，断言失败也会收尾。
 */
async function guarded(page, fn) {
    try {
        await fn();
    } finally {
        await page.eval(`(document.querySelectorAll('[data-confirm-leave]').forEach(el => el.removeAttribute('data-confirm-leave')), true)`);
    }
}

/** 等条件成立（popstate、确认框都是异步的） */
async function waitFor(page, expr) {
    for (let i = 0; i < 50; i++) {
        if (await page.eval(expr)) return;
        await new Promise(r => setTimeout(r, 20));
    }
    throw new Error('等待超时：' + expr);
}

suite('页面地址参数与离开前确认', '/__test__/core/section-route.html', ({ test }) => {
    test('点菜单离开带参数的地址：去掉参数，并新增一条历史记录', async page => {
        await prepare(page);
        const r = await page.eval(`(() => {
            history.replaceState(null, '', '/environments?id=5');
            showSection('environments', null, { updateHistory: false });
            const before = history.length;
            document.querySelector('.menu-item[data-section="environments"]').click();
            return { url: ${URL_NOW}, added: history.length - before };
        })()`);
        assert.deepStrictEqual(r, { url: '/environments', added: 1 });
    });

    test('站内信链接带参数：切到对应页面，地址保留参数', async page => {
        await prepare(page);
        await page.eval(`(() => {
            history.replaceState(null, '', '/users');
            window.__apiStub = { '/api/inbox/7/read': {} };
            openInboxMessage(7, '/environments?id=5');
            return true;
        })()`);
        await waitFor(page, `${ACTIVE} === 'environments-section'`);
        assert.strictEqual(await page.eval(URL_NOW), '/environments?id=5');
    });

    test('页面里的链接带参数：同样切页面并保留参数', async page => {
        await prepare(page);
        await page.eval(`(() => {
            history.replaceState(null, '', '/users');
            const a = document.createElement('a');
            a.href = '/environments?id=6';
            a.id = 'deepLink';
            a.textContent = 'go';
            document.body.appendChild(a);
            return true;
        })()`);
        await page.click('#deepLink');
        await waitFor(page, `${ACTIVE} === 'environments-section'`);
        assert.strictEqual(await page.eval(URL_NOW), '/environments?id=6');
        assert.strictEqual(await page.eval('window.__navigatedAway'), false);
    });

    test('声明了离开前确认、有改动：点菜单先问，选「继续编辑」留在原页', async page => {
        await guarded(page, async () => {
            await openFormPage(page, { guard: true, answer: false });
            await page.eval(`(document.querySelector('.menu-item[data-section="users"]').click(), true)`);
            await waitFor(page, `window.__asked === 1`);
            assert.strictEqual(await page.eval(ACTIVE), 'environments-section');
            assert.strictEqual(await page.eval(URL_NOW), '/environments');
        });
    });

    test('声明了离开前确认、有改动：选「放弃修改」才切走', async page => {
        await guarded(page, async () => {
            await openFormPage(page, { guard: true, answer: true });
            await page.eval(`(document.querySelector('.menu-item[data-section="users"]').click(), true)`);
            await waitFor(page, `${ACTIVE} === 'users-section'`);
            assert.strictEqual(await page.eval('window.__asked'), 1);
            assert.strictEqual(await page.eval(URL_NOW), '/users');
        });
    });

    test('没声明离开前确认：有改动也直接切走，不问', async page => {
        await openFormPage(page, { guard: false, answer: false });
        await page.eval(`(document.querySelector('.menu-item[data-section="users"]').click(), true)`);
        assert.strictEqual(await page.eval(ACTIVE), 'users-section');
        assert.strictEqual(await page.eval('window.__asked'), 0);
    });

    test('声明了离开前确认、有改动：浏览器后退先问，选「继续编辑」时地址回到原来的', async page => {
        await guarded(page, async () => {
            await page.eval(`(history.replaceState(null, '', '/users'), true)`);
            await openFormPage(page, { guard: true, answer: false });
            await page.eval(`(history.pushState({ section: 'environments' }, '', '/environments?view=new'), true)`);
            await page.eval(`(history.back(), true)`);
            await waitFor(page, `window.__asked === 1`);
            await waitFor(page, `${URL_NOW} === '/environments?view=new'`);
            assert.strictEqual(await page.eval(ACTIVE), 'environments-section');
            assert.strictEqual(await page.eval(`document.getElementById('leaveInput').value`), 'abc');
        });
    });

    test('声明了离开前确认、有改动：浏览器后退选「放弃修改」就按后退的地址显示', async page => {
        await guarded(page, async () => {
            await page.eval(`(history.replaceState(null, '', '/users'), showSection('users'), true)`);
            await openFormPage(page, { guard: true, answer: true });
            await page.eval(`(history.pushState({ section: 'environments' }, '', '/environments?view=new'), true)`);
            await page.eval(`(history.back(), true)`);
            await waitFor(page, `window.__asked === 1`);
            await waitFor(page, `${URL_NOW} === '/environments'`);
            assert.strictEqual(await page.eval(ACTIVE), 'environments-section');
        });
    });

    test('声明了离开前确认、有改动：关闭或刷新标签页时浏览器会提示', async page => {
        await guarded(page, async () => {
            await openFormPage(page, { guard: true, answer: false });
            const prevented = await page.eval(`(() => {
                const e = new Event('beforeunload', { cancelable: true });
                window.dispatchEvent(e);
                return e.defaultPrevented;
            })()`);
            assert.strictEqual(prevented, true);
        });
    });

    test('没有改动时：点菜单、关闭标签页都不提示', async page => {
        await guarded(page, async () => {
            await prepare(page);
            const r = await page.eval(`(() => {
                history.replaceState(null, '', '/environments');
                showSection('environments');
                document.getElementById('environments-section').setAttribute('data-confirm-leave', '');
                window.__asked = 0;
                window.confirmDialog = async () => { window.__asked++; return false; };
                document.querySelector('.menu-item[data-section="users"]').click();
                const e = new Event('beforeunload', { cancelable: true });
                window.dispatchEvent(e);
                return { active: ${ACTIVE}, asked: window.__asked, prevented: e.defaultPrevented };
            })()`);
            assert.deepStrictEqual(r, { active: 'users-section', asked: 0, prevented: false });
        });
    });

    test('合并掉的旧页签地址：登记别名后打开的是新页签，地址里的 #旧页签 保留（由页签自己定位）', async page => {
        await prepare(page);
        const r = await page.eval(`(() => {
            window.loadComponents = () => {};
            registerConfigTabAlias('old-component', 'component');
            history.replaceState(null, '', '/credentials#old-component');
            showSection('credentials-config', null, { updateHistory: false, tab: 'old-component' });
            const active = document.querySelector('#credentials-config-section .tab-btn.active').dataset.tab;
            return { active, hash: location.hash };
        })()`);
        assert.deepStrictEqual(r, { active: 'component', hash: '#old-component' });
    });
});
