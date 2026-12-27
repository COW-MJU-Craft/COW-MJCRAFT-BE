package com.example.cowmjucraft.domain.order.service;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
public class MailOutboxDeliveryService {

    private final OrderMailContentReader orderMailContentReader;
    private final EmailService emailService;

    public void deliver(MailOutboxMessage message) {
        emailService.sendOrderMail(message, orderMailContentReader.read(message.orderId()));
    }
}
