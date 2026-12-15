#!/usr/bin/env node
/**
 * 全局函数 / 变量重名检查（只读，不改任何文件）。
 *
 *   node scripts/dev/check-global-names.js            有重名时退出码 1
 *   node scripts/dev/check-global-names.js -v         同时打印扫描了哪些文件、各有多少个顶层声明
 *   node scripts/dev/check-global-names.js --ext-module <模块目录>   指定带扩展页面的模块（可写多次；
 *                                                     不指定时自动发现，见 ext-modules.js）
 *
 * 为什么要查：页面脚本都是普通 <script>（不是 ES module），顶层的 function、let、const、var、class
 * 都在同一个全局作用域里。两个文件声明了同名函数时，后加载的会悄悄覆盖先加载的，不报错；
 * 同名的 let / const / class 则会让后加载的整个脚本报错不执行。
 * 例：企业版上线任务 ext/deploy/tasks.js 曾声明 loadRegistryCapabilities，覆盖了核心 system.js 的同名函数，
 * 企业版组件页因此一直拿不到默认镜像仓库，「默认」标记不显示。
 *
 * 扫描范围：核心 static/js 和扩展模块 static/ext 下的 .js，不含 js/vendor、*.min.js，以及含 import / export 的模块脚本。
 * 只认写在行首（没有缩进）的声明，即顶层声明；函数体里的声明有缩进，不算。
 */
'use strict';

const fs = require('fs');
const path = require('path');

const repoRoot = path.resolve(__dirname, '..', '..');
const staticDir = [
    'core/src/main/resources/static',
    'src/main/resources/static'
].map(p => path.join(repoRoot, p)).find(p => fs.existsSync(path.join(p, 'js/utils.js')));
if (!staticDir) {
    console.error('找不到 static 目录（js/utils.js）');
    process.exit(2);
}
const { findExtModules } = require('./ext-modules');
let extModules;
let cliArgs;
try {
    ({ modules: extModules, args: cliArgs } = findExtModules(repoRoot, process.argv.slice(2)));
} catch (e) {
    console.error(e.message);
    process.exit(2);
}
const verbose = cliArgs.includes('-v');

// 仓库外的模块（--ext-module 指到别处）显示绝对路径
const rel = f => {
    const r = path.relative(repoRoot, f);
    return (r.startsWith('..') ? f : r).split(path.sep).join('/');
};

function walk(dir, out) {
    if (!fs.existsSync(dir)) return out;
    for (const name of fs.readdirSync(dir).sort()) {
        const full = path.join(dir, name);
        const stat = fs.statSync(full);
        if (stat.isDirectory()) {
            if (name !== 'vendor') walk(full, out);
        } else if (name.endsWith('.js') && !name.endsWith('.min.js')) {
            out.push(full);
        }
    }
    return out;
}

const files = walk(path.join(staticDir, 'js'), []);
for (const m of extModules) walk(m.extDir, files);

const DECL = /^(?:async\s+)?function\s*\*?\s*([A-Za-z_$][\w$]*)\s*\(|^(?:let|const|var|class)\s+([A-Za-z_$][\w$]*)/gm;
const MODULE_SYNTAX = /^\s*(?:import|export)\s/m;

const owners = new Map();
for (const f of files) {
    const src = fs.readFileSync(f, 'utf8');
    if (MODULE_SYNTAX.test(src)) {
        if (verbose) console.log(`跳过（模块脚本）: ${rel(f)}`);
        continue;
    }
    let count = 0;
    for (const m of src.matchAll(DECL)) {
        const name = m[1] || m[2];
        const line = src.slice(0, m.index).split('\n').length;
        if (!owners.has(name)) owners.set(name, []);
        owners.get(name).push(`${rel(f)}:${line}`);
        count++;
    }
    if (verbose) console.log(`${rel(f)}: ${count} 个顶层声明`);
}

const duplicates = [...owners.entries()]
    .filter(([, places]) => new Set(places.map(p => p.replace(/:\d+$/, ''))).size > 1)
    .sort(([a], [b]) => a.localeCompare(b));

if (duplicates.length) {
    console.log(`全局名称重名 ${duplicates.length} 个（不同脚本的顶层声明同名，后加载的会覆盖或报错）：`);
    for (const [name, places] of duplicates) console.log(`  ${name}: ${places.join('、')}`);
    console.log('处理：给其中一方改个更具体的名字（如带上模块前缀），或把共用逻辑放到核心的公共脚本里只声明一次。');
    process.exit(1);
}
console.log(`全局名称检查通过（${files.length} 个脚本）`);
