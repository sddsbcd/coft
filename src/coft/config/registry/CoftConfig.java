package coft.config.registry;

/** COFT 配置总入口：唯一定义 schema，模块只通过路径读快照。 */
public final class CoftConfig {
    private static final ConfigSchema SCHEMA = new ConfigSchema()
            .defineFloat("tank/default/trackForce");

    private CoftConfig() { }

    public static ConfigSchema schema() { return SCHEMA; }

    public static ConfigStore load() { return ConfigStore.standard(SCHEMA); }
}
