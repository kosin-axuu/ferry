package cn.axuu.kosin.dbsearch.abs;

public abstract class FeatureSearchThreadLocal {

    private static final ThreadLocal<String> THREAD_LOCAL = ThreadLocal.withInitial(String::new);

    protected void setData(String value) {
        THREAD_LOCAL.set(value);
    }

    protected String getData() {
        return THREAD_LOCAL.get();
    }

    protected void clearData() {
        THREAD_LOCAL.remove();
    }

}
