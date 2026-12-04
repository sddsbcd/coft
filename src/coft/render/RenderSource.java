package coft.render;

import coft.loop.PoseFrame;
import coft.loop.Snapshot;

/**
 * 渲染侧唯一读取入口：物理出版什么，这里就只能读到什么。
 * 实现方负责把 {@link Snapshot}（车/事件）与 {@link PoseFrame}（角色）合成 {@link RenderFrame}。
 */
public interface RenderSource {

    Snapshot snapshot();

    boolean poseReady();

    long poseTick();

    /** 拷贝一份一致姿势帧；失败返回 false，调用方保留上一帧。 */
    boolean latestPose(PoseFrame dst);

    RenderFrame frame();
}
