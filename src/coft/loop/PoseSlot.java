package coft.loop;

import java.util.concurrent.locks.StampedLock;

/**
 * 单缓冲姿势槽：写者用 tryWriteLock（永不阻塞），读者用 tryReadLock 快速拷一份。
 *
 * <p>为什么不用 seqlock：并发审计抓到过 44~58 次半帧——Java 对非 volatile 数组的
 * 数据竞争没有“读到中间值也能事后发现”的保证，光靠 fences 不可靠。StampedLock 的
 * 读锁能保证拷贝期间不被写；写者拿不到锁就丢这一帧（渲染下一帧再来），绝不阻塞物理。
 */
public final class PoseSlot {

    private final StampedLock lock = new StampedLock();
    private final PoseFrame frame = new PoseFrame();
    private final PoseFrame scratch = new PoseFrame();
    private long writeStamp;
    private boolean writing;

    /** 开始写；拿不到锁时返回 scratch（commit 会丢弃，不影响已发布帧）。 */
    public PoseFrame beginWrite(long tick) {
        writeStamp = lock.tryWriteLock();
        writing = writeStamp != 0L;
        PoseFrame f = writing ? frame : scratch;
        f.clear(tick);
        return f;
    }

    public void endWrite() {
        if (writing) {
            writing = false;
            lock.unlockWrite(writeStamp);
        }
    }

    public PoseFrame frame() {
        return frame;
    }

    /** 尝试拷贝一致帧；读锁拿不到返回 false（调用方保留上一帧）。 */
    public boolean tryRead(PoseFrame dst) {
        long stamp = lock.tryReadLock();
        if (stamp == 0L) {
            return false;
        }
        try {
            copy(frame, dst);
            return true;
        } finally {
            lock.unlockRead(stamp);
        }
    }

    private static void copy(PoseFrame src, PoseFrame dst) {
        dst.tick = src.tick;
        dst.enemyCount = src.enemyCount;
        System.arraycopy(src.playerPose, 0, dst.playerPose, 0, PoseFrame.POSE_FLOATS);
        System.arraycopy(src.enemyPose, 0, dst.enemyPose, 0, src.enemyPose.length);
        System.arraycopy(src.enemyId, 0, dst.enemyId, 0, src.enemyId.length);
        System.arraycopy(src.enemyAlive, 0, dst.enemyAlive, 0, src.enemyAlive.length);
    }
}
