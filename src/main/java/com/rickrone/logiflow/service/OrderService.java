package com.rickrone.logiflow.service;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.rickrone.logiflow.model.dto.OrderCreateDTO;
import com.rickrone.logiflow.model.vo.OrderVO;

public interface OrderService {
  String submitOrder(OrderCreateDTO dto, String username);

  /**
   * 分页查询当前用户提交的申领订单。
   *
   * @param username 当前登录用户名，用于限定数据范围
   * @param orderNo  订单号模糊匹配，可为空
   * @param status   订单状态精确匹配，可为空
   */
  Page<OrderVO> getMyOrderPage(String username, long pageNum, long pageSize, String orderNo, Integer status);

  /**
   * 按订单号查询当前用户的订单（精确匹配）。
   *
   * @param username 当前登录用户名，用于限定数据范围
   * @param orderNo  订单流水号
   * @return 订单 VO；订单不存在或不属于当前用户时返回 null
   */
  OrderVO getMyOrderByOrderNo(String username, String orderNo);
}
