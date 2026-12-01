package com.intuit.tank.runner.method;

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

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Map.Entry;
import java.util.stream.Collectors;

import org.apache.commons.lang3.StringUtils;
import org.apache.commons.lang3.math.NumberUtils;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import com.intuit.tank.harness.APITestHarness;
import com.intuit.tank.harness.data.AssignmentData;
import com.intuit.tank.harness.data.HDRequest;
import com.intuit.tank.harness.data.HDResponse;
import com.intuit.tank.harness.data.Header;
import com.intuit.tank.harness.data.RequestStep;
import com.intuit.tank.harness.data.ValidationData;
import com.intuit.tank.harness.functions.FunctionHandler;
import com.intuit.tank.harness.logging.LogUtil;
import com.intuit.tank.harness.test.data.Variables;
import com.intuit.tank.http.BaseRequest;
import com.intuit.tank.http.BaseResponse;
import com.intuit.tank.http.HttpRequestFactory;
import com.intuit.tank.http.HttpResponseFactory;
import com.intuit.tank.http.xml.XMLRequest;
import com.intuit.tank.logging.LogEventType;
import com.intuit.tank.logging.LoggingProfile;
import com.intuit.tank.results.TankResultBuilder;
import com.intuit.tank.runner.ErrorContainer;
import com.intuit.tank.runner.TestStepContext;
import com.intuit.tank.script.RequestDataPhase;
import com.intuit.tank.script.ScriptConstants;
import com.intuit.tank.vm.api.enumerated.ValidationType;
import com.intuit.tank.vm.common.TankConstants;
import com.intuit.tank.vm.common.util.ValidationUtil;

public class RequestRunner implements Runner {

    private static Logger LOG = LogManager.getLogger(RequestRunner.class);

    private String uniqueName;
    private BaseRequest baseRequest;
    private BaseResponse baseResponse;
    private RequestStep testStep;
    private Variables variables;

    private String host;
    private String loggingKey;
    private String method;
    private String path;
    private String port;
    private String reqFormat;
    private String protocol;
    private String respFormat;
    private TestStepContext tsc;

    private HDResponse response;
    private ResponseRules rules;

    /**
     * @param context
     */
    RequestRunner(TestStepContext context) {
        this.tsc = context;
        variables = context.getVariables();
        testStep = (RequestStep) context.getTestStep();
        response = testStep.getResponse();
        rules = new ResponseRules(context, response);
        uniqueName = context.getUniqueName();
        initialize();
    }

    /**
     * initializes the variables
     */
    private void initialize() {
        HDRequest request = testStep.getRequest();
        HDResponse response = testStep.getResponse();
        // set proxy if proxyVariables are set
        String proxy = variables.getVariable("TANK_HTTP_PROXY");
        if (StringUtils.isNotBlank(proxy)) {
            try {
                int proxyPort = 80;
                if (proxy.startsWith("http://")) {
                    proxy = proxy.substring(7);
                } else if (proxy.startsWith("https://")) {
                    proxy = proxy.substring(8);
                    proxyPort = 443;
                }
                String[] proxyInfo = StringUtils.split(proxy, ':');
                if (proxyInfo.length > 2) {
                    LOG.error("Proxy should be specified as proxyHost:proxyPort.");
                } else {
                    if (proxyInfo.length == 2) {
                        proxyPort = NumberUtils.toInt(proxyInfo[1]);
                    }
                    String proxyHost = proxyInfo[0];
                    tsc.getHttpClient().setProxy(proxyHost, proxyPort);
                    
                }
            } catch (Exception e) {
                LOG.error("Error setting proxy " + proxy + ": " + e, e);
            }
        }

        host = processHost(request.getHost());
        loggingKey = request.getLoggingKey();
        method = request.getMethod();
        path = processPath(request.getPath());
        reqFormat = StringUtils.isEmpty(request.getReqFormat()) ? "nvp" : request.getReqFormat();
        protocol = processProtocol(request.getProtocol());
        port = processPort(request.getPort());
        if (port == null) {
            port = "-1";
        }

        respFormat = StringUtils.isEmpty(response.getRespFormat()) ? "json" : response.getRespFormat();

        baseRequest = HttpRequestFactory.getHttpRequest(reqFormat, tsc.getHttpClient());
        baseRequest.setHost(host);
        baseRequest.setProtocol(protocol);
        baseRequest.setPort(port);
        baseRequest.setPath(path);

        List<Header> postDatas = request.getPostDatas();
        List<Header> queryStringPairs = request.getQueryString();
        List<Header> requestHeaders = request.getRequestHeaders();
        processQueryString(queryStringPairs);
        populateHeaders(requestHeaders);
        baseResponse = HttpResponseFactory.getHttpResponse(respFormat);
        populatePostData(postDatas);
        if (!StringUtils.isBlank(request.getPayload()) && !reqFormat.equalsIgnoreCase(ScriptConstants.NVP_TYPE)) {
            String payload = request.getPayload();
            baseRequest.setBody(variables.evaluate(payload));
        }
        LogUtil.getLogEvent().setRequest(baseRequest);
        //unset proxy TODO: add proxy and noproxy requ3est objects
        tsc.getHttpClient().setProxy(null, -1);
    }

    /*
     * (non-Javadoc)
     * 
     * @see com.intuit.tank.runner.method.Runner#execute()
     */
    @Override
    public String execute() {
        String validation = TankConstants.HTTP_CASE_PASS;
        if (APITestHarness.getInstance().getAgentRunData().getActiveProfile() == LoggingProfile.TRACE) {
            LOG.info(LogUtil.getLogMessage("Executing step..."));
        }
        if (checkPreValidations()) {
            if (LOG.isDebugEnabled()
                    || APITestHarness.getInstance().getAgentRunData().getActiveProfile() == LoggingProfile.VERBOSE
                    || APITestHarness.getInstance().getAgentRunData().getActiveProfile() == LoggingProfile.TRACE) {
                LOG.info(LogUtil.getLogMessage("Skipping request because of Pre-Validation."));
            }
            return TankConstants.HTTP_CASE_PASS;
        }
        try {
            if (method.equalsIgnoreCase("GET")) {
                baseRequest.doGet(baseResponse);
            } else if (method.equalsIgnoreCase("POST")) {
                baseRequest.doPost(baseResponse);
            } else if (method.equalsIgnoreCase("PUT")) {
                baseRequest.doPut(baseResponse);
            } else if (method.equalsIgnoreCase("PATCH")) {
                baseRequest.doPatch(baseResponse);
            } else if (method.equalsIgnoreCase("DELETE")) {
                baseRequest.doDelete(baseResponse);
            } else if (method.equalsIgnoreCase("OPTIONS")) {
                baseRequest.doOptions(baseResponse);
            }
        } catch (Throwable e) {
            LOG.error(
                    LogUtil.getLogMessage("Unexpected Exception executing request: " + e.toString(), LogEventType.IO),
                    e);
        }
        if (APITestHarness.getInstance().getTPSMonitor().isEnabled()) {
            if (!StringUtils.isEmpty(loggingKey)) {
                APITestHarness.getInstance().getTPSMonitor().addToMap(loggingKey, baseRequest);
            }
        }
        validation = processValidations(variables, "", baseResponse);
        LogUtil.getLogEvent().setValidationStatus(validation);
        if (APITestHarness.getInstance().getAgentRunData().getActiveProfile() == LoggingProfile.VERBOSE) {
            LOG.info(LogUtil.getLogMessage("Made Call ..."));
        }
        processVariables(variables, baseResponse);
        if (APITestHarness.getInstance().getAgentRunData().getActiveProfile() == LoggingProfile.TRACE) {
            LOG.info(LogUtil.getLogMessage("Variables Processed. Exiting ..."));
        }
        if (!APITestHarness.getInstance().isDebug()) {
            processPerfResponse(validation, uniqueName, Integer.valueOf(variables.getVariable("THREAD_ID")),
                    baseRequest,
                    baseResponse);
        }
        tsc.setRequest(baseRequest);
        tsc.setResponse(baseResponse);
        return validation;
    }

    /**
     * 
     * Processes the perf response, logs the results.
     * 
     * @param result
     * @param uniqueName
     * @param threadNum
     * @param req
     * @param resp
     */
    private void processPerfResponse(String result, String uniqueName, int threadNum, BaseRequest req, BaseResponse resp) {
        reportResult(tsc, loggingKey, result, req, resp);
    }

    /**
     * Queues the step's timing for the results store when it has a logging key, and adds it to any running timer.
     */
    static void reportResult(TestStepContext tsc, String loggingKey, String result, BaseRequest req,
            BaseResponse resp) {
        try {
            TankResultBuilder builder = new TankResultBuilder();
            builder.withJobId(APITestHarness.getInstance().getAgentRunData().getJobId())
                    .withInstanceId(APITestHarness.getInstance().getAgentRunData().getInstanceId());
            if (resp != null) {
                builder.withResponseTime((int) resp.getResponseTime());
                builder.withStatusCode(resp.getHttpCode());
                builder.withResponseSize(resp.getResponseBytes() != null ? resp.getResponseBytes().length : 0);
            }
            if (!result.equalsIgnoreCase(TankConstants.HTTP_CASE_PASS)) {
                builder.withError(true);
            }
            if (!StringUtils.isEmpty(loggingKey)) {
                builder.withRequestName(loggingKey);
                APITestHarness.getInstance().queueTimingResult(builder.build());
            }
            // else {
            // APITestHarness.getInstance().getTPMonitor().addToMap(TPSMonitor.NOT_LOGGED_KEY, req);
            // }
            if (tsc.getTimerMap().isActive()) {
                tsc.getTimerMap().addResult(builder.build());
            }
        } catch (Exception e) {
            LOG.warn("Error: req" + req + " : resp=" + resp + "  : " + e, e);
        }
    }

    private boolean checkPreValidations() {
        return rules.checkPreValidations();
    }

    private String processValidations(Variables variables, String uniqueName, BaseResponse reqResponse) {
        return rules.processValidations(variables, uniqueName, reqResponse);
    }

    private void processVariables(Variables variables, BaseResponse reqResponse) {
        rules.processVariables(variables, reqResponse);
    }

    /**
     * Adds the post data to the base request
     * 
     * @param postDatas
     */
    private void populatePostData(List<Header> postDatas) {
        for (int i = postDatas.size(); --i >= 0;) {
            Header header = postDatas.get(i);
            String value = header.getValue();
            if ((baseRequest instanceof XMLRequest) && header.getKey().startsWith("ns:")) {
                baseRequest.setNamespace(header.getKey().substring(3), value);
                postDatas.remove(i);
            }
        }
        for (Header header : postDatas) {
            if (header.getAction().equalsIgnoreCase("remove")) {
                // this.request.item.getName());
            } else if (header.getAction().equalsIgnoreCase("add") || header.getAction().equalsIgnoreCase("set")) {
                String value = header.getValue();
                if (ValidationUtil.isFunction(value)) {
                    value = FunctionHandler.executeFunction(value, variables);
                } else if (ValidationUtil.isVariable(value)) {
                    value = variables.getVariable(value);
                }
                value = variables.evaluate(value);
                baseRequest.setKey(header.getKey(), value);
            }
        }
    }

    /**
     * Adds the headers to the baseRequest.
     * 
     * @param requestHeaders
     */
    private void populateHeaders(List<Header> requestHeaders) {
        for (Header header : requestHeaders) {
            if (header.getAction().equalsIgnoreCase("remove")) {
                baseRequest.removeHeader(header.getKey());
            } else if (header.getAction().equalsIgnoreCase("add") || header.getAction().equalsIgnoreCase("set")) {
                String value = header.getValue();
                if (ValidationUtil.isFunction(value)) {
                    value = FunctionHandler.executeFunction(value, variables);
                } else if (ValidationUtil.isVariable(value)) {
                    value = variables.getVariable(value);
                }
                value = variables.evaluate(value);
                if (header.getKey().equalsIgnoreCase("Content-Type")) {
                    baseRequest.setContentType(value.split(";")[0]);
                    if (value.split(";").length == 2 && (value.split(";")[1].contains("charset="))) {
                        baseRequest.setContentTypeCharSet(value.split("charset=")[1]);
                    }
                } else {
                    baseRequest.addHeader(header.getKey(), value);
                }
            }
        }
        // now add configured headers
        Map<String, String> headerMap = tsc.getParent().getHeaderMap();
        if (headerMap != null) {
            for (Entry<String, String> entry : headerMap.entrySet()) {
                baseRequest.addHeader(entry.getKey(), entry.getValue());
            }
        }
    }

    /**
     * Adds the query string to the baseRequest
     * 
     * @param queryString
     */
    private void processQueryString(List<Header> queryString) {
        for (Header header : queryString) {
            if (header.getAction().equalsIgnoreCase("remove")) {
                baseRequest.removeURLVariable(header.getKey());
            } else if (header.getAction().equalsIgnoreCase("add") || header.getAction().equalsIgnoreCase("set")) {
                String value = header.getValue();
                if (ValidationUtil.isFunction(value)) {
                    value = FunctionHandler.executeFunction(value, variables);
                } else if (ValidationUtil.isVariable(value)) {
                    value = variables.getVariable(value);
                }
                value = variables.evaluate(value);
                baseRequest.addURLVariable(header.getKey(), value);
            }
        }
    }

    /**
     * process the value of the host and returns the actual value if it is a function or a variable definition.
     * 
     * @param host
     * @return
     */
    private String processHost(String host) {
        if (host != null) {
            if (ValidationUtil.isFunction(host)) {
                host = FunctionHandler.executeFunction(host, variables);
            } else if (ValidationUtil.isVariable(host)) {
                host = variables.getVariable(host);
            }
            host = variables.evaluate(host);
        }
        return host;
    }

    /**
     * process the value of the path and returns the actual value if it is a function.
     * 
     * @param path
     * @return
     */
    private String processPath(String path) {
        if (ValidationUtil.isFunction(path)) {
            path = FunctionHandler.executeFunction(path, variables);
        } else if (ValidationUtil.isVariable(path)) {
            path = variables.getVariable(path);
        }
        if (StringUtils.isBlank(path)) {
            path = "/";
        }
        path = variables.evaluate(path);
        return path;
    }

    /**
     * process the value of the host and returns the actual value if it is a function definition.
     * 
     * @param port
     * @return
     */
    private String processPort(String port) {
        if (ValidationUtil.isFunction(port)) {
            port = FunctionHandler.executeFunction(port, variables);
        }
        return port;
    }

    private String processProtocol(String protocol) {
        if (protocol != null) {
            if (ValidationUtil.isFunction(protocol)) {
                protocol = FunctionHandler.executeFunction(protocol, variables);
            } else if (ValidationUtil.isVariable(protocol)) {
                protocol = variables.getVariable(protocol);
            }
            protocol = variables.evaluate(protocol);
        }
        return protocol;
    }

    public void setBaseResponse(BaseResponse newBaseResponse){
        this.baseResponse = newBaseResponse;
    }
}
