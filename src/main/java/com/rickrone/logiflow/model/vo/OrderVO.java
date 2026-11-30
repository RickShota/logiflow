package com.rickrone.logiflow.model.vo;

import lombok.Data;

import java.time.LocalDateTime;

/**
 * 申领订单出参：在订单实体之外补充物资名称，方便前端直接展示。
 */
@Data
public class OrderVO {
  private String orderNo;
  private Long materialId;
  private String materialName;
  private Integer quantity;
  private Integer status;
  private String remark;
  private LocalDateTime createTime;
}
