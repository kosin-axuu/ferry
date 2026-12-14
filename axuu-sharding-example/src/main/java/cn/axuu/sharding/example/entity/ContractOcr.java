package cn.axuu.sharding.example.entity;

import java.time.LocalDateTime;

/**
 * 合同 OCR 识别信息（逻辑表：contract_ocr，按 file_id 路由至 2 库 × 10 表 contract_ocr_00..09）。
 */
public class ContractOcr {

    private Long id;
    private String contractCode;
    private String name;
    private String value;
    private String fileId;
    private String contractDate;
    private LocalDateTime createdTs;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public String getContractCode() { return contractCode; }
    public void setContractCode(String contractCode) { this.contractCode = contractCode; }
    public String getName() { return name; }
    public void setName(String name) { this.name = name; }
    public String getValue() { return value; }
    public void setValue(String value) { this.value = value; }
    public String getFileId() { return fileId; }
    public void setFileId(String fileId) { this.fileId = fileId; }
    public String getContractDate() { return contractDate; }
    public void setContractDate(String contractDate) { this.contractDate = contractDate; }
    public LocalDateTime getCreatedTs() { return createdTs; }
    public void setCreatedTs(LocalDateTime createdTs) { this.createdTs = createdTs; }
}
