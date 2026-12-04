package coft.config.registry;

/** 配置错误：带路径/层/来源，启动期直接抛出，禁止静默兜底。 */
public final class ConfigException extends RuntimeException {
    private static final long serialVersionUID = 1L;
    public ConfigException(String message) { super(message); }
    public ConfigException(String message, Throwable cause) { super(message, cause); }
}
