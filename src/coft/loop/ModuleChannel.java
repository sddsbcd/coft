package coft.loop;

import java.util.Objects;
import java.util.function.IntPredicate;

/**
 * 中枢物理模块的独立命令通道。
 *
 * <p>中枢只负责把命令按 kind 路由到模块自己的命令环；模块的 worker / 快照槽 / 生命周期
 * 仍归模块自己管。这样坦克与飞机可以共用同一个 {@link Hub} 的步号，而不会争抢同一个
 * {@link CommandRing}，也不需要把飞机字段塞进坦克的 {@code Snapshot}。</p>
 *
 * <p>通道由 {@link Hub#registerModule(String, IntPredicate)} 创建；模块 worker 直接消费
 * {@link #commands()}。模块名在同一个 Hub 内唯一，kind 路由先注册者优先。</p>
 */
public final class ModuleChannel {
    private final Hub hub;
    private final String name;
    private final IntPredicate acceptsCommand;
    private final CommandRing commands = new CommandRing();

    ModuleChannel(Hub hub, String name, IntPredicate acceptsCommand) {
        this.hub = Objects.requireNonNull(hub, "hub");
        this.name = Objects.requireNonNull(name, "name");
        this.acceptsCommand = Objects.requireNonNull(acceptsCommand, "acceptsCommand");
    }

    public String name() {
        return name;
    }

    /** 本模块专属的命令环；必须只有一个消费者（通常是对应 worker）。 */
    public CommandRing commands() {
        return commands;
    }

    /** 该命令 kind 是否路由给本模块。 */
    public boolean accepts(int kind) {
        return acceptsCommand.test(kind);
    }

    /**
     * 直接把命令投进本模块的命令环（仍带上 Hub 当前步号）。
     * 非本模块的命令 kind 不投递并返回 false；环满也返回 false。
     */
    public boolean submit(int kind, float a, float b, float c) {
        if (!accepts(kind)) {
            return false;
        }
        return commands.push(hub.step(), kind, a, b, c);
    }
}
