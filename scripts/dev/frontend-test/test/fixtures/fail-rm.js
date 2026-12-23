'use strict';
/**
 * 自测用的预加载脚本（node --require）：模拟「删不掉浏览器临时目录」。
 * 实际场景是 Chrome 主进程退出后，网络服务子进程还在往 profile 目录里写最后几个文件，
 * fs.rmSync 删到一半撞上新文件而报 ENOTEMPTY。这里先照常删掉目录（不留垃圾），再抛出同样的错误。
 * 只影响 opsflow-frontend-chrome-* 目录，其他删除不受影响。
 */
const fs = require('fs');

const realRmSync = fs.rmSync;
fs.rmSync = function (target, options) {
    if (String(target).includes('opsflow-frontend-chrome-')) {
        realRmSync.call(fs, target, options);
        const error = new Error("ENOTEMPTY: directory not empty, rmdir '" + target + "/Default'");
        error.code = 'ENOTEMPTY';
        throw error;
    }
    return realRmSync.call(fs, target, options);
};
