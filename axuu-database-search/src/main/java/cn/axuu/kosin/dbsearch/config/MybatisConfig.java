package cn.axuu.kosin.dbsearch.config;

import cn.axuu.kosin.dbsearch.interceptor.FeatureSearchMyBatisQueryInterceptor;
import com.github.pagehelper.PageInterceptor;
import jakarta.annotation.PostConstruct;
import org.apache.ibatis.session.SqlSessionFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Configuration;

import java.util.List;

/**
 * Mybatis拦截器自动配置
 *
 * @author 王瑞敏
 * @date 2023-08-17
 */
@Configuration
public class MybatisConfig {

    @Autowired
    private List<SqlSessionFactory> sqlSessionFactoryList;

    /**
     * 设置 MyBatis 同类型拦截器执行顺序
     */
    @PostConstruct
    public void addMysqlInterceptor() {
        PageInterceptor pageInterceptor = new PageInterceptor();
        FeatureSearchMyBatisQueryInterceptor executorInterceptor = new FeatureSearchMyBatisQueryInterceptor();
        for (SqlSessionFactory sqlSessionFactory : sqlSessionFactoryList) {
            org.apache.ibatis.session.Configuration configuration = sqlSessionFactory.getConfiguration();
            // 分页拦截器
            configuration.addInterceptor(pageInterceptor);
            // 高级搜索拦截器
            configuration.addInterceptor(executorInterceptor);
        }
    }

}
