package cn.axuu.featuresearch.abs;

import cn.axuu.featuresearch.model.FeatureSearchContext;

/**
 * 高级搜索线程上下文容器。
 * <p>
 * 既支持传统的继承访问方式，也提供静态方法供服务层或测试代码显式设置/清理上下文。
 */
public abstract class FeatureSearchThreadLocal {

    private static final ThreadLocal<FeatureSearchContext> CONTEXT_HOLDER = new ThreadLocal<>();

    public static void setContext(FeatureSearchContext context) {
        if (context == null) {
            CONTEXT_HOLDER.remove();
        } else {
            CONTEXT_HOLDER.set(context);
        }
    }

    public static FeatureSearchContext getContext() {
        return CONTEXT_HOLDER.get();
    }

    public static void clearContext() {
        CONTEXT_HOLDER.remove();
    }

    protected void setData(FeatureSearchContext context) {
        setContext(context);
    }

    protected FeatureSearchContext getData() {
        return getContext();
    }

    protected void clearData() {
        clearContext();
    }
}
