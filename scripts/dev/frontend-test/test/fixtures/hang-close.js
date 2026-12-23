'use strict';
/**
 * 自测用的预加载脚本（node --require）：模拟「Chrome 关不掉」。
 * 发给浏览器的 Browser.close 不发出去，对主进程的 SIGTERM 不生效，close() 只能等超时后 SIGKILL 主进程。
 * 这时 Linux 上 zygote / renderer / 网络服务等子进程成了孤儿，还会继续往 profile 目录里写一会儿；
 * 用来检查强杀之后临时目录和 Chrome 进程有没有被收拾干净。SIGKILL 照常发出。
 */
const childProcess = require('child_process');

const realSpawn = childProcess.spawn;
childProcess.spawn = function (...args) {
    const proc = realSpawn.apply(this, args);
    const pipe = proc.stdio && proc.stdio[3];
    if (pipe && typeof pipe.write === 'function') {
        const realWrite = pipe.write.bind(pipe);
        pipe.write = (chunk, ...rest) => String(chunk).includes('"method":"Browser.close"') ? true : realWrite(chunk, ...rest);
    }
    const realKill = proc.kill.bind(proc);
    proc.kill = signal => (signal === undefined || signal === 'SIGTERM') ? true : realKill(signal);
    return proc;
};
