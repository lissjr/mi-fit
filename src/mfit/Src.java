package com.hanxing.mifit;

import java.util.List;
import java.util.Map;

/** 数据源接口：本地库和云端都实现同一套取数方法，上层解析逻辑不用分辨来源 */
public interface Src {
    List<Map<String, Object>> readTail(String table, int limit) throws Exception;

    List<Map<String, Object>> readTableObjects(String table) throws Exception;
}
