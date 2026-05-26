package com.keyang.ontology.controller;

import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ResponseBody;

@Controller
public class ConsoleController {
    @GetMapping("/")
    @ResponseBody
    public ResponseEntity<Void> root() {
        return ResponseEntity.noContent().build();
    }

    @GetMapping({"/console", "/console/"})
    public String console() {
        return "forward:/console/index.html";
    }
}
