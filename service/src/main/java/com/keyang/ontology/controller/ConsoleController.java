package com.keyang.ontology.controller;

import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;

@Controller
public class ConsoleController {
    @GetMapping({"/", "/console", "/console/"})
    public String console() {
        return "forward:/index.html";
    }
}
