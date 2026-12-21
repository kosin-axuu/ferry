package cn.axuu.featuresearch.controller;

import cn.axuu.featuresearch.entity.ConfigRecord;
import cn.axuu.featuresearch.entity.FormConfig;
import cn.axuu.featuresearch.entity.FormFieldConfig;
import cn.axuu.featuresearch.entity.FormFieldOption;
import cn.axuu.featuresearch.model.FormSchemaVO;
import cn.axuu.featuresearch.service.FeatureSearchMetadataService;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 高级搜索三个表的元数据管理 REST 接口。
 * <p>
 * 覆盖表单配置表（{@code axuu_form_config}）、
 * 表单字段配置表（{@code axuu_form_field_config}）、
 * 配置记录表（{@code axuu_config_record}）以及前端弹窗初始化聚合 Schema 接口。
 */
@RestController
@RequestMapping("${axuu.featuresearch.metadata-api-prefix:/axuu/featuresearch}")
public class FeatureSearchMetadataController {

    private final FeatureSearchMetadataService metadataService;

    public FeatureSearchMetadataController(FeatureSearchMetadataService metadataService) {
        this.metadataService = metadataService;
    }

    // ==================== 表单配置 ====================

    @GetMapping("/forms")
    public List<FormConfig> listForms() {
        return metadataService.listForms();
    }

    @GetMapping("/forms/{code}/schema")
    public ResponseEntity<FormSchemaVO> getFormSchema(@PathVariable("code") String code,
                                                      @RequestParam(value = "catelog", required = false) Integer catelog) {
        FormSchemaVO schema = metadataService.getFormSchema(code, catelog);
        if (schema == null) {
            return ResponseEntity.notFound().build();
        }
        return ResponseEntity.ok(schema);
    }

    @PostMapping("/forms")
    public FormConfig createForm(@RequestBody FormConfig form) {
        return metadataService.createForm(form);
    }

    @PutMapping("/forms/{id}")
    public FormConfig updateForm(@PathVariable("id") Integer id, @RequestBody FormConfig form) {
        form.setId(id);
        return metadataService.updateForm(form);
    }

    @DeleteMapping("/forms/{id}")
    public Map<String, Object> deleteForm(@PathVariable("id") Integer id) {
        metadataService.deleteForm(id);
        return deleted(id);
    }

    // ==================== 表单字段配置 ====================

    @GetMapping("/forms/{mainId}/fields")
    public List<FormFieldConfig> listFields(@PathVariable("mainId") Integer mainId,
                                            @RequestParam(value = "catelog", required = false) Integer catelog) {
        return metadataService.listFields(mainId, catelog);
    }

    @PostMapping("/fields")
    public FormFieldConfig createField(@RequestBody FormFieldConfig field) {
        return metadataService.createField(field);
    }

    @PutMapping("/fields/{id}")
    public FormFieldConfig updateField(@PathVariable("id") Integer id, @RequestBody FormFieldConfig field) {
        field.setId(id);
        return metadataService.updateField(field);
    }

    @DeleteMapping("/fields/{id}")
    public Map<String, Object> deleteField(@PathVariable("id") Integer id) {
        metadataService.deleteField(id);
        return deleted(id);
    }

    // ==================== 字段值选项映射 ====================

    @GetMapping("/fields/{fieldId}/options")
    public List<FormFieldOption> listOptions(@PathVariable("fieldId") Integer fieldId) {
        return metadataService.listOptions(fieldId);
    }

    @PostMapping("/options")
    public FormFieldOption createOption(@RequestBody FormFieldOption option) {
        return metadataService.createOption(option);
    }

    @PutMapping("/options/{id}")
    public FormFieldOption updateOption(@PathVariable("id") Integer id, @RequestBody FormFieldOption option) {
        option.setId(id);
        return metadataService.updateOption(option);
    }

    @PutMapping("/fields/{fieldId}/options")
    public List<FormFieldOption> replaceFieldOptions(@PathVariable("fieldId") Integer fieldId,
                                                     @RequestBody List<FormFieldOption> options) {
        return metadataService.replaceFieldOptions(fieldId, options);
    }

    @DeleteMapping("/options/{id}")
    public Map<String, Object> deleteOption(@PathVariable("id") Integer id) {
        metadataService.deleteOption(id);
        return deleted(id);
    }

    // ==================== 配置记录 ====================

    @GetMapping("/forms/{mainId}/records")
    public List<ConfigRecord> listRecords(@PathVariable("mainId") Integer mainId,
                                          @RequestParam(value = "catelog", required = false) Integer catelog) {
        return metadataService.listRecords(mainId, catelog);
    }

    @PostMapping("/records")
    public ConfigRecord createRecord(@RequestBody ConfigRecord record) {
        return metadataService.createRecord(record);
    }

    @PutMapping("/records/{id}")
    public ConfigRecord updateRecord(@PathVariable("id") Integer id, @RequestBody ConfigRecord record) {
        record.setId(id);
        return metadataService.updateRecord(record);
    }

    @PutMapping("/records/{id}/default")
    public Map<String, Object> setDefaultRecord(@PathVariable("id") Integer id) {
        metadataService.setDefaultRecord(id);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("updated", true);
        result.put("defaultId", id);
        return result;
    }

    @DeleteMapping("/records/{id}")
    public Map<String, Object> deleteRecord(@PathVariable("id") Integer id) {
        metadataService.deleteRecord(id);
        return deleted(id);
    }

    private static Map<String, Object> deleted(Integer id) {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("deleted", true);
        result.put("id", id);
        return result;
    }
}
