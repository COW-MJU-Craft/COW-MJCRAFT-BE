package com.example.cowmjucraft.domain.order.repository;

import com.example.cowmjucraft.domain.order.entity.OrderBuyer;
import java.util.Collection;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface OrderBuyerRepository extends JpaRepository<OrderBuyer, Long> {

    List<OrderBuyer> findAllByOrderIdIn(Collection<Long> orderIds);

    /** 주문자 이메일은 입력한 그대로 저장돼 있어 대소문자를 가리지 않고 찾는다. */
    List<OrderBuyer> findAllByEmailIgnoreCase(String email);
}
