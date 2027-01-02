package com.duiye.reader

import java.io.File
import java.net.StandardProtocolFamily
import java.net.UnixDomainSocketAddress
import java.nio.ByteBuffer
import java.nio.channels.Channels
import java.nio.channels.FileChannel
import java.nio.channels.FileLock
import java.nio.channels.ServerSocketChannel
import java.nio.channels.SocketChannel
import java.nio.file.StandardOpenOption
import kotlin.concurrent.thread

/** 同一用户只开一个实例：后来的把参数交给先开的那个，然后退出。两个实例同时写书架会互相覆盖。 */
class Single(dir: File) {
    private val sock = File(dir, "app.sock")
    private val lockFile = FileChannel.open(File(dir, "app.lock").toPath(), StandardOpenOption.CREATE, StandardOpenOption.WRITE)
    private var lock: FileLock? = null

    /** 抢到锁才是第一个实例。进程无论怎么结束，锁都会随之释放。 */
    fun first(): Boolean { lock = lockFile.tryLock(); return lock != null }

    /** 数据都已存好，让出位置：此后再启动就是新的实例，不会把参数交给一个正在退出的进程。 */
    fun release() { sock.delete(); runCatching { lock?.release() } }

    fun send(args: List<String>): Boolean {
        // 先开的实例可能还在启动，等它一会儿
        repeat(20) {
            val ok = runCatching {
                SocketChannel.open(UnixDomainSocketAddress.of(sock.path)).use { it.write(ByteBuffer.wrap(args.joinToString("\u0000").toByteArray())) }
            }.isSuccess
            if (ok) return true
            Thread.sleep(150)
        }
        return false
    }

    fun listen(onArgs: (List<String>) -> Unit) {
        sock.delete()
        val server = ServerSocketChannel.open(StandardProtocolFamily.UNIX).bind(UnixDomainSocketAddress.of(sock.path))
        thread(isDaemon = true, name = "single") {
            while (true) runCatching {
                server.accept().use { c -> onArgs(Channels.newInputStream(c).readNBytes(64 * 1024).decodeToString().split('\u0000').filter { it.isNotEmpty() }) }
            }
        }
    }
}
