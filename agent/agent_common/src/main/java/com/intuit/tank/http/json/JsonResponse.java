package com.intuit.tank.http.json;

/*
 * #%L
 * Intuit Tank Agent (apiharness)
 * %%
 * Copyright (C) 2011 - 2015 Intuit Inc.
 * %%
 * All rights reserved. This program and the accompanying materials
 * are made available under the terms of the Eclipse Public License v1.0
 * which accompanies this distribution, and is available at
 * http://www.eclipse.org/legal/epl-v10.html
 * #L%
 */

import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;

import org.apache.commons.jxpath.JXPathContext;
import org.apache.commons.lang3.StringUtils;
import org.apache.commons.lang3.math.NumberUtils;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.json.JSONException;
import org.json.JSONObject;

import com.intuit.tank.http.BaseResponse;

import tools.jackson.databind.json.JsonMapper;

public class JsonResponse extends BaseResponse {

    static protected Logger logger = LogManager.getLogger(JsonResponse.class);
    private static final JsonMapper JSON_MAPPER = JsonMapper.builder().build();
    @SuppressWarnings("rawtypes")
    private Map jsonMap = null;

    public JsonResponse() {
        this("");
    }

    public JsonResponse(String resp) {
        this.setResponseBody(resp);
    }

    @Override
    public void setResponseBody(String body) {
        this.response = cleanString(body);
    }

    @Override
    public void setResponseBody(byte[] byteArray) {
        this.responseSize = byteArray.length;
        this.response = cleanString(new String(byteArray));
    }

    @Override
    public String getValue(String key) {

        try {
            if (NumberUtils.isDigits(key)) {
                Integer.parseInt(key);
                JSONObject jsonResponse = new JSONObject(this.response);
                return (String) jsonResponse.get(key);
            }
        } catch (NumberFormatException | JSONException ignored) { }
        try {
            if (this.jsonMap == null) {
                initialize();
            }
            String keyTrans = key.replace("@", "");
            // note that indexing is 1 based not zero based
            JXPathContext context = JXPathContext.newContext(this.jsonMap);
            String output = URLDecoder.decode(String.valueOf(context.getValue(keyTrans)), StandardCharsets.UTF_8);
            return (output.equalsIgnoreCase("null")) ? "" : output;
        } catch (Exception ex) {
            return "";
        }
    }
    
    @Override
    public void releaseParsedData() {
        this.jsonMap = null;
    }

    private String cleanString(String input) {
        return input == null ? null :
                input.strip()
                        .replace("\r", "")
                        .replace("\n", "");
    }

    private void initialize() {
        Map<?, ?> map = null;
        if (StringUtils.isNotEmpty(response)) {
            try {
                map = JSON_MAPPER.readValue(response, HashMap.class);
            } catch (Exception ex) {
                logger.warn("Unable to parse the response string as a JSON object: {}", response, ex);
            }
        }
        jsonMap = (map != null) ? map : Collections.emptyMap();
    }

}
