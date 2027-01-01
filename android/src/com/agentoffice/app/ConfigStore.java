package com.agentoffice.app;

import org.json.JSONObject;

/** Local encrypted seat configuration storage (url / model / key). */
public interface ConfigStore {
    JSONObject load(String id) throws Exception;
    void save(String id, JSONObject cfg) throws Exception;
    void clear(String id) throws Exception;
}
