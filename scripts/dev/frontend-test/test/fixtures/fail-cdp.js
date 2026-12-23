'use strict';
/**
 * 自测用的预加载脚本（node --require）：模拟「浏览器启动后，初始化时某一步 CDP 调用失败」。
 * 把发给浏览器的 Page.enable 改成不存在的方法，浏览器返回协议错误，launch() 因此抛出；
 * 这时 Chrome 进程已经起来了，用来检查失败后它和临时目录有没有被收拾掉。
 */
const childProcess = require('child_process');

const realSpawn = childProcess.spawn;
childProcess.spawn = function (...args) {
    const proc = realSpawn.apply(this, args);
    const pipe = proc.stdio && proc.stdio[3];
    if (pipe && typeof pipe.write === 'function') {
        const realWrite = pipe.write.bind(pipe);
        pipe.write = (chunk, ...rest) => realWrite(String(chunk).replace('"method":"Page.enable"', '"method":"Page.selfTestNoSuchMethod"'), ...rest);
    }
    return proc;
};
