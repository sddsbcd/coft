package coft.flight.aero;

/**
 * 控制面向量到当前偏角（弧度）的查询接口。
 *
 * <p>气动 solver 对绑定了 controlId 的 cell 调用
 * {@code deflectionRad(controlId)}，局部有效迎角偏移为
 * {@code controlSign * controlGain * deflectionRad}。正偏角是否增大升力由 cell
 * 的 controlSign 决定；没有绑定或返回 0 时不影响气动表查表。</p>
 *
 * <p>实现不得保留 solver 的 scratch 引用；每次查询应只读当前作动器位置。</p>
 */
@FunctionalInterface
public interface ControlDeflections {
    double deflectionRad(String controlId);

    /** 所有控制面零偏角。 */
    ControlDeflections NONE = controlId -> 0.0;
}
