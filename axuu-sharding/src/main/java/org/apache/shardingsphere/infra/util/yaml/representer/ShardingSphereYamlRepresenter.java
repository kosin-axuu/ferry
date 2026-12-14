package org.apache.shardingsphere.infra.util.yaml.representer;

import org.apache.shardingsphere.infra.util.spi.ShardingSphereServiceLoader;
import org.apache.shardingsphere.infra.util.yaml.representer.processor.DefaultYamlTupleProcessor;
import org.apache.shardingsphere.infra.util.yaml.representer.processor.ShardingSphereYamlTupleProcessor;
import org.apache.shardingsphere.infra.util.yaml.shortcuts.ShardingSphereYamlShortcuts;
import org.yaml.snakeyaml.DumperOptions;
import org.yaml.snakeyaml.DumperOptions.FlowStyle;
import org.yaml.snakeyaml.introspector.Property;
import org.yaml.snakeyaml.nodes.Node;
import org.yaml.snakeyaml.nodes.NodeTuple;
import org.yaml.snakeyaml.nodes.Tag;
import org.yaml.snakeyaml.representer.Representer;

import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Map.Entry;

/**
 * ShardingSphere 5.4.0 与 SnakeYAML 2.x（Spring Boot 3 / 4 默认版本）兼容补丁。
 * <p>
 * ShardingSphere 5.4.0 原始类仅在构造器中调用了 SnakeYAML 1.33 的无参 {@code super()}，
 * 在 SnakeYAML 2.x 下会触发 {@code NoSuchMethodError}；改为 {@code super(new DumperOptions())}
 * 即可让 ShardingSphere 5.4.0 原生运行在 Spring Boot 3.x / 4.x 上而无需降级宿主 SnakeYAML。
 */
public final class ShardingSphereYamlRepresenter extends Representer {

    public ShardingSphereYamlRepresenter() {
        super(new DumperOptions());
        Map<String, Class<?>> yamlShortcuts = new HashMap<>();
        ShardingSphereServiceLoader.getServiceInstances(ShardingSphereYamlShortcuts.class).stream()
                .map(ShardingSphereYamlShortcuts::getYamlShortcuts)
                .forEach(yamlShortcuts::putAll);
        yamlShortcuts.forEach((key, value) -> addClassTag(value, new Tag(key)));
    }

    @Override
    protected NodeTuple representJavaBeanProperty(final Object javaBean, final Property property,
                                                  final Object propertyValue, final Tag customTag) {
        NodeTuple presentTuple = super.representJavaBeanProperty(javaBean, property, propertyValue, customTag);
        for (ShardingSphereYamlTupleProcessor each : ShardingSphereServiceLoader.getServiceInstances(ShardingSphereYamlTupleProcessor.class)) {
            if (property.getName().equals(each.getTupleName())) {
                return each.process(presentTuple);
            }
        }
        return new DefaultYamlTupleProcessor().process(presentTuple);
    }

    @Override
    protected Node representMapping(final Tag tag, final Map<?, ?> mapping, final FlowStyle flowStyle) {
        Map<Object, Object> skippedEmptyValuesMapping = new LinkedHashMap<>(mapping.size(), 1.0F);
        for (Entry<?, ?> entry : mapping.entrySet()) {
            if (entry.getValue() instanceof Collection && ((Collection<?>) entry.getValue()).isEmpty()) {
                continue;
            }
            if (entry.getValue() instanceof Map && ((Map<?, ?>) entry.getValue()).isEmpty()) {
                continue;
            }
            skippedEmptyValuesMapping.put(entry.getKey(), entry.getValue());
        }
        return super.representMapping(tag, skippedEmptyValuesMapping, flowStyle);
    }
}
