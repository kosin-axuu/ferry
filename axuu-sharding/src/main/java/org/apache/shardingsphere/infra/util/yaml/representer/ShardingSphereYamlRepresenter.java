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
 * ShardingSphere 5.4.0 与不同 SnakeYAML 版本的兼容补丁。
 * <p>
 * ShardingSphere 5.4.0 原始类仅在构造器中调用了 SnakeYAML 1.33 的无参 {@code super()}，
 * 在部分 SnakeYAML 版本下会触发 {@code NoSuchMethodError}；改为 {@code super(new DumperOptions())}
 * 可显式传递 DumperOptions，保持与 ShardingSphere 5.4.0 的兼容。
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
