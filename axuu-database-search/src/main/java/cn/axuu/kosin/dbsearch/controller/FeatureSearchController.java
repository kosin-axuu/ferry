package cn.axuu.kosin.dbsearch.controller;

import cn.axuu.kosin.dbsearch.service.FeatureSearchService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping(value = "/featureSearch")
public class FeatureSearchController {

    private final Logger log = LoggerFactory.getLogger(getClass());

    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();

    @Autowired
    private FeatureSearchService service;

    @GetMapping(value = "/search")
    public String search() {
        service.search();
        return "";
    }


}
