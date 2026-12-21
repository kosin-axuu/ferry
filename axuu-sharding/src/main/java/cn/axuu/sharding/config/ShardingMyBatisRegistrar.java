package cn.axuu.sharding.config;

import cn.axuu.sharding.annotation.EnableShardingMyBatis;
import org.mybatis.spring.mapper.MapperScannerConfigurer;
import org.springframework.beans.factory.support.BeanDefinitionBuilder;
import org.springframework.beans.factory.support.BeanDefinitionRegistry;
import org.springframework.context.annotation.ImportBeanDefinitionRegistrar;
import org.springframework.core.annotation.AnnotationAttributes;
import org.springframework.core.type.AnnotationMetadata;
import org.springframework.util.ClassUtils;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.stream.Collectors;

/**
 * 解析 {@link EnableShardingMyBatis}，将目标包下的原生 MyBatis Mapper 绑定到
 * {@code axuuShardingSqlSessionTemplate}，不干扰宿主应用默认的 JPA 或 MyBatis-Plus 扫描。
 */
public class ShardingMyBatisRegistrar implements ImportBeanDefinitionRegistrar {

    @Override
    public void registerBeanDefinitions(AnnotationMetadata importingClassMetadata, BeanDefinitionRegistry registry) {
        AnnotationAttributes attrs = AnnotationAttributes.fromMap(
                importingClassMetadata.getAnnotationAttributes(EnableShardingMyBatis.class.getName()));
        if (attrs == null) {
            return;
        }
        List<String> basePackages = new ArrayList<>();
        basePackages.addAll(Arrays.stream(attrs.getStringArray("value"))
                .filter(StringUtils::hasText).collect(Collectors.toList()));
        basePackages.addAll(Arrays.stream(attrs.getStringArray("basePackages"))
                .filter(StringUtils::hasText).collect(Collectors.toList()));
        for (Class<?> clazz : attrs.getClassArray("basePackageClasses")) {
            basePackages.add(ClassUtils.getPackageName(clazz));
        }
        if (basePackages.isEmpty()) {
            basePackages.add(ClassUtils.getPackageName(importingClassMetadata.getClassName()));
        }

        String sqlSessionTemplateRef = attrs.getString("sqlSessionTemplateRef");
        if (!StringUtils.hasText(sqlSessionTemplateRef)) {
            sqlSessionTemplateRef = AxuuShardingBeanNames.SQL_SESSION_TEMPLATE;
        }

        String beanName = importingClassMetadata.getClassName() + "#AxuuShardingMapperScannerConfigurer";
        BeanDefinitionBuilder builder = BeanDefinitionBuilder.genericBeanDefinition(MapperScannerConfigurer.class);
        builder.addPropertyValue("processPropertyPlaceHolders", true);
        builder.addPropertyValue("sqlSessionTemplateBeanName", sqlSessionTemplateRef);
        builder.addPropertyValue("basePackage", basePackages.stream().distinct().collect(Collectors.joining(",")));
        registry.registerBeanDefinition(beanName, builder.getBeanDefinition());
    }
}
