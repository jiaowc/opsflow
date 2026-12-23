'use strict';
/**
 * 前端测试用的静态服务，只监听 127.0.0.1 的随机端口：
 *   /__test__/core/<文件>       core 的测试 fixture（core/src/test/js/fixtures）
 *   /__test__/<模块名>/<文件>   扩展模块的测试 fixture（<模块>/src/test/js/fixtures）
 *   /ext/<扩展 id>/<文件>       扩展模块的页面（<模块>/src/main/resources/static/ext）
 *   /<文件>                     核心静态资源（core/src/main/resources/static），和线上路径一致
 * 扩展模块的查找和 check-*.js 相同（见 ../ext-modules.js：--ext-module → OPSFLOW_EXT_MODULES → 自动发现）。
 * 只提供文件，不代理 API；页面要的接口由 fixture 里的 fetch 桩返回。
 */
const fs = require('fs');
const http = require('http');
const path = require('path');
const { findExtModules } = require('../ext-modules');

const repoRoot = path.resolve(__dirname, '..', '..', '..');
const STATIC = path.join('src', 'main', 'resources', 'static');
const FIXTURES = path.join('src', 'test', 'js', 'fixtures');

const TYPES = {
    '.html': 'text/html; charset=utf-8',
    '.js': 'text/javascript; charset=utf-8',
    '.css': 'text/css; charset=utf-8',
    '.json': 'application/json; charset=utf-8',
    '.svg': 'image/svg+xml',
    '.png': 'image/png',
    '.ico': 'image/x-icon',
    '.woff2': 'font/woff2'
};

function coreDir() {
    const dir = path.join(repoRoot, 'core');
    if (!fs.existsSync(path.join(dir, STATIC))) {
        throw new Error('找不到核心静态资源目录：' + path.join(dir, STATIC));
    }
    return dir;
}

/**
 * 扩展模块 fixture 的挂载名：一般是模块目录名；目录名是 core 时（如企业版的 ee/core）用上一级目录名，
 * 避免和核心的 /__test__/core/ 冲突。企业版测试因此统一写 /__test__/ee/。
 */
function fixtureMountName(moduleDir) {
    const name = path.basename(moduleDir);
    return name === 'core' ? path.basename(path.dirname(moduleDir)) : name;
}

/** 路由表：[前缀, 目录]，按顺序匹配；一个前缀可以对应多个目录（扩展模块的 /ext/） */
function buildMounts(extModuleDirs) {
    const modules = extModuleDirs
        ? extModuleDirs.map(d => ({ dir: path.resolve(d), extDir: path.join(path.resolve(d), STATIC, 'ext') }))
        : findExtModules(repoRoot, []).modules;
    const core = coreDir();
    const mounts = [['/__test__/core/', [path.join(core, FIXTURES)]]];
    for (const m of modules) {
        mounts.push(['/__test__/' + fixtureMountName(m.dir) + '/', [path.join(m.dir, FIXTURES)]]);
    }
    mounts.push(['/ext/', modules.map(m => m.extDir)]);
    mounts.push(['/', [path.join(core, STATIC)]]);
    return mounts;
}

function resolveFile(mounts, urlPath) {
    for (const [prefix, dirs] of mounts) {
        if (!urlPath.startsWith(prefix)) continue;
        const rest = urlPath.slice(prefix.length);
        for (const dir of dirs) {
            const file = path.join(dir, rest);
            if (!file.startsWith(dir + path.sep)) continue;
            if (fs.existsSync(file) && fs.statSync(file).isFile()) return file;
        }
        return null;
    }
    return null;
}

/**
 * 启动服务，返回 { url, close }。
 * @param {{extModules?: string[]}} [options] 不传 extModules 时按 ext-modules.js 的规则查找
 */
function start(options) {
    const mounts = buildMounts(options && options.extModules);
    const server = http.createServer((req, res) => {
        let urlPath;
        try {
            urlPath = decodeURIComponent(new URL(req.url, 'http://127.0.0.1').pathname);
        } catch (e) {
            res.writeHead(400);
            res.end();
            return;
        }
        const file = resolveFile(mounts, urlPath);
        if (!file) {
            res.writeHead(404, { 'content-type': 'text/plain; charset=utf-8' });
            res.end('not found: ' + urlPath);
            return;
        }
        res.writeHead(200, {
            'content-type': TYPES[path.extname(file)] || 'application/octet-stream',
            'cache-control': 'no-store'
        });
        fs.createReadStream(file).pipe(res);
    });
    return new Promise((resolve, reject) => {
        server.once('error', reject);
        server.listen(0, '127.0.0.1', () => {
            resolve({
                url: 'http://127.0.0.1:' + server.address().port,
                close: () => new Promise(r => server.close(() => r()))
            });
        });
    });
}

module.exports = { start };
