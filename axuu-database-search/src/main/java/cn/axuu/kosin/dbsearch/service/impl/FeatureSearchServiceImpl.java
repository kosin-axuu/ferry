package cn.axuu.kosin.dbsearch.service.impl;

import cn.axuu.kosin.dbsearch.dao.FeatureSearchDao;
import cn.axuu.kosin.dbsearch.service.FeatureSearchService;
import com.github.pagehelper.PageInfo;
import com.github.pagehelper.page.PageMethod;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Map;

@Service
public class FeatureSearchServiceImpl implements FeatureSearchService {

    private final Logger log = LoggerFactory.getLogger(getClass());

    @Autowired
    private FeatureSearchDao searchDao;

    @Override
    public void search() {
        PageMethod.startPage(1, 10);
        List<Map> test = searchDao.search(1);
        PageInfo<Map> pageInfo = new PageInfo<>(test);
        log.debug("查询数据: {}", pageInfo.getList());
    }

}
