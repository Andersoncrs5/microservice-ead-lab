package com.lab.eda.order.controllers;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

@RestController
@RequestMapping("/help")
public class HelpController {

    @GetMapping("/{id}")
    public String generateUUID() {
        return UUID.randomUUID().toString();
    }

}
