package coft.loop;

/**
 * 双缓冲姿势出版：写者填一帧、commit 翻转；读者读当前帧（seqlock 保证一致）。
 * 本期只签名/骨架，尚未挂到 PhysicsWorker。
 */
public final class PosePublisher {

    private final PoseSlot[] slots = {new PoseSlot(), new PoseSlot()};
    private volatile int active;
    private int writing;

    /** 开始写后台帧：返回可写的 PoseFrame。 */
    public PoseFrame begin(long tick) {
        writing = 1 - active;
        PoseSlot s = slots[writing];
        return s.beginWrite(tick);
    }

    /** 提交后台帧并翻转。 */
    public void commit() {
        slots[writing].endWrite();
        active = writing;
    }

    /** 读当前帧；成功返回 true。 */
    public boolean latest(PoseFrame dst) {
        return slots[active].tryRead(dst);
    }

    public long tick() {
        return slots[active].frame().tick;
    }
}
