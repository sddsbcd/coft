package coft.sim;

/**
 * 物理地形高度来源。
 *
 * 必须是**与渲染同一个高度函数**——视觉地形与物理地形一旦分裂，玩家就会看到
 * "车悬在斜坡上方"或"车头扎进地里"。计划书 §4.3 的铁律，接口留在这里就是为了钉死它。
 */
public interface GroundHeight {

    /** 平地源：自检/工具专用，高度恒 0。与真实地形同一接口，绝不另造公式。 */
    GroundHeight FLAT = (x, z) -> 0f;

    /** 世界坐标 (x,z) 处的地面高度 m。 */
    float heightAt(float x, float z);
}
