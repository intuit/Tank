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
import java.util.stream.Collectors;

import org.apache.commons.lang3.StringUtils;
import org.apache.commons.lang3.math.NumberUtils;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import com.intuit.tank.harness.data.AssignmentData;
import com.intuit.tank.harness.data.HDResponse;
import com.intuit.tank.harness.data.ValidationData;
import com.intuit.tank.harness.functions.FunctionHandler;
import com.intuit.tank.harness.logging.LogUtil;
import com.intuit.tank.harness.test.data.Variables;
import com.intuit.tank.http.BaseResponse;
import com.intuit.tank.logging.LogEventType;
import com.intuit.tank.logging.LoggingProfile;
import com.intuit.tank.runner.ErrorContainer;
import com.intuit.tank.runner.TestStepContext;
import com.intuit.tank.script.RequestDataPhase;
import com.intuit.tank.vm.api.enumerated.ValidationType;
import com.intuit.tank.vm.common.TankConstants;
import com.intuit.tank.vm.common.util.ValidationUtil;

/**
 * Applies a step's validations and assignments to a response. Shared by request steps and WebSocket steps, which
 * present a received message as a response.
 */
class ResponseRules {

    private static final Logger LOG = LogManager.getLogger(ResponseRules.class);
    private static final String EQUALS_ANY_DELIMITER = "||";

    private final TestStepContext tsc;
    private final HDResponse response;
    private final Variables variables;

    ResponseRules(TestStepContext tsc, HDResponse response) {
        this.tsc = tsc;
        this.response = response;
        this.variables = tsc.getVariables();
    }

    /**
     * Process the validation
     * 
     * @return
     */
    boolean checkPreValidations() {
        boolean ret = false;
        List<ValidationData> validations = new ArrayList<ValidationData>(response.getValidation().getHeaderValidation());
        validations.addAll(response.getValidation().getBodyValidation());
        validations.addAll(response.getValidation().getCookieValidation());
        validations = filterPhase(RequestDataPhase.POST_REQUEST, validations);
        for (ValidationData item : validations) {
            item = item.copy();
            if (ValidationUtil.isVariable(item.getKey()) && variables.variableExists(item.getKey())) {
                item.setKey(variables.getVariable(item.getKey()));
            } else if (ValidationUtil.isFunction(item.getKey())) {
                item.setKey(FunctionHandler.executeFunction(item.getKey(), variables));
            }
            if (ValidationUtil.isVariable(item.getValue()) && variables.variableExists(item.getValue())) {
                item.setValue(variables.getVariable(item.getValue()));
            } else if (ValidationUtil.isFunction(item.getValue())) {
                item.setValue(FunctionHandler.executeFunction(item.getValue(), variables));
            }
            item.setKey(variables.evaluate(item.getKey()));
            item.setValue(variables.evaluate(item.getValue()));
            if (item.getKey() != null && item.getValue() != null) {
                ret = evaluateResult(item.getKey(), item.getValue(), item.getCondition(),
                        variables);
            }
        }
        return ret;
    }

    /**
     * Process the validation
     * 
     * @return
     */
    String processValidations(Variables variables, String uniqueName, BaseResponse reqResponse) {

        String testStepResult = TankConstants.HTTP_CASE_PASS;
        List<ValidationData> headerValidation = filterPhase(RequestDataPhase.PRE_REQUEST, response.getValidation()
                .getHeaderValidation());
        List<ValidationData> bodyValidation = filterPhase(RequestDataPhase.PRE_REQUEST, response.getValidation()
                .getBodyValidation());
        List<ValidationData> cookieValidation = filterPhase(RequestDataPhase.PRE_REQUEST, response.getValidation()
                .getCookieValidation());

        if (!headerValidation.isEmpty() || !bodyValidation.isEmpty() || !cookieValidation.isEmpty()) {
            String testCaseResult = TankConstants.HTTP_CASE_PASS;
            if (reqResponse.getHttpCode() == -1) {
                LOG.error(LogUtil.getLogMessage("Failure due to IO Error."));
                return TankConstants.HTTP_CASE_FAIL;
            }

            for (ValidationData item : headerValidation) {
                ValidationData original = item.copy();
                item = item.copy();
                if (ValidationUtil.isVariable(item.getValue()) && variables.variableExists(item.getValue())) {
                    item.setValue(variables.getVariable(item.getValue()));
                } else if (ValidationUtil.isFunction(item.getValue())) {
                    item.setValue(FunctionHandler.executeFunction(item.getValue(), variables));
                }
                item.setValue(variables.evaluate(item.getValue()));

                if (item.getKey().toUpperCase().startsWith(TankConstants.HTTP_CASE_HTTP)) {
                    testCaseResult = this.validateHTTP(original, item, variables, reqResponse.getHttpCode(),
                            reqResponse.getHttpMsg(), uniqueName);
                } else {
                    testCaseResult = this.validateHeader(original, item, variables, reqResponse, uniqueName);
                }
                if (!testCaseResult.equalsIgnoreCase(TankConstants.HTTP_CASE_PASS)) {
                    testStepResult = TankConstants.HTTP_CASE_FAIL;
                }
            }

            for (ValidationData item : bodyValidation) {
                ValidationData original = item.copy();
                item = item.copy();
                if (ValidationUtil.isVariable(item.getValue()) && variables.variableExists(item.getValue())) {
                    item.setValue(variables.getVariable(item.getValue()));
                } else if (ValidationUtil.isFunction(item.getValue())) {
                    item.setValue(FunctionHandler.executeFunction(item.getValue(), variables));
                }
                item.setValue(variables.evaluate(item.getValue()));

                testCaseResult = validateBody(original, item, variables, reqResponse, uniqueName);
                if (!testCaseResult.equalsIgnoreCase(TankConstants.HTTP_CASE_PASS)) {
                    testStepResult = TankConstants.HTTP_CASE_FAIL;
                }
            }

            for (ValidationData item : cookieValidation) {
                ValidationData original = item.copy();
                item = item.copy();
                if (ValidationUtil.isVariable(item.getValue()) && variables.variableExists(item.getValue())) {
                    item.setValue(variables.getVariable(item.getValue()));
                } else if (ValidationUtil.isFunction(item.getValue())) {
                    item.setValue(FunctionHandler.executeFunction(item.getValue(), variables));
                }
                item.setValue(variables.evaluate(item.getValue()));

                testCaseResult = validateCookie(original, item, variables, reqResponse, uniqueName);
                if (!testCaseResult.equalsIgnoreCase(TankConstants.HTTP_CASE_PASS)) {
                    testStepResult = TankConstants.HTTP_CASE_FAIL;
                }
            }
        }
        return testStepResult;
    }

    /**
     * @param phase
     * @param list
     * @return
     */
    private List<ValidationData> filterPhase(RequestDataPhase phase, List<ValidationData> list) {
        return list.stream().filter(d -> d.getPhase() != phase).collect(Collectors.toList());
    }

    /**
     * Populate the function data
     * 
     * @param value
     *            The function name
     * @return The function value
     */
    private String processFunction(String value, Variables variables) {
        String returnValue = value;
        if (FunctionHandler.validFunction(returnValue)) {
            returnValue = FunctionHandler.executeFunction(returnValue, variables);
        }
        return returnValue != null ? returnValue : "";
    }

    /**
     * Process the assignment defined in the response content and update the Variables set with updated values.
     * 
     * @param variables
     * @param reqResponse
     */
    void processVariables(Variables variables, BaseResponse reqResponse) {
        List<AssignmentData> bodyVariable = response.getAssignment().getBodyVariable();
        List<AssignmentData> headerVariable = this.response.getAssignment().getHeaderVariable();
        List<AssignmentData> cookieVariable = this.response.getAssignment().getCookieVariable();
        if (reqResponse.getHttpCode() == -1) {
            return;
        }
        for (AssignmentData assignmentData : headerVariable) {
            String headerKey = stripEquals(assignmentData.getValue());
            if (ValidationUtil.isVariable(headerKey)) {
                headerKey = variables.getVariable(headerKey);
            } else if (ValidationUtil.isFunction(headerKey)) {

                headerKey = FunctionHandler.executeFunction(headerKey, variables);
            }
            headerKey = variables.evaluate(headerKey);
            String realValue = reqResponse.getHttpHeader(headerKey);
            if (realValue == null) {
                realValue = "";
            }
            LOG.debug("Setting variable " + assignmentData.getKey() + "=" + realValue);
            variables.addVariable(assignmentData.getKey(), realValue);
        }

        for (AssignmentData assignmentData : cookieVariable) {
            String cookieKey = stripEquals(assignmentData.getValue());
            if (ValidationUtil.isVariable(cookieKey)) {
                cookieKey = variables.getVariable(cookieKey);
            } else if (ValidationUtil.isFunction(cookieKey)) {
                cookieKey = FunctionHandler.executeFunction(cookieKey, variables);
            }
            cookieKey = variables.evaluate(cookieKey);
            String realValue = reqResponse.getCookie(cookieKey);
            if (realValue == null) {
                realValue = "";
            }
            variables.addVariable(assignmentData.getKey(), realValue);
            LOG.debug("Setting variable " + assignmentData.getKey() + "=" + realValue);
        }

        for (AssignmentData assignmentData : bodyVariable) {
            String value = stripEquals(assignmentData.getValue());
            String realValue = null;
            if (ValidationUtil.isFunction(value)) {
                realValue = FunctionHandler.executeFunction(value, variables, reqResponse.getResponseBody());
            } else {
                value = variables.evaluate(value);
                realValue = reqResponse.getValue(value);
            }
            if (realValue == null) {
                realValue = "";
            }
            variables.addVariable(assignmentData.getKey(), realValue);
            LOG.debug("Setting variable " + assignmentData.getKey() + "=" + realValue);
        }
    }

    private String stripEquals(String value) {
        if (value.length() > 0 && value.startsWith("=")) {
            value = value.substring(1);
        }
        return value;
    }

    /**
     * Populate the variable data
     * 
     * @param value
     *            The variable name
     * @return The variable value
     */
    private String processVariable(Variables variables, String value) {
        if (value == null) {
            return null;
        } else if (StringUtils.isEmpty(value)) {
            return "";
        }
        String returnValue = value;
        if (ValidationUtil.isVariable(returnValue)) {
            returnValue = variables.getVariable(returnValue);
        }
        return returnValue != null ? returnValue : "";
    }

    /**
     * Validate the raw HTTP data
     * 
     * @param item
     *            The validation item
     * @return TRUE if matches; FALSE otherwise
     */
    private String validateHTTP(ValidationData original, ValidationData item, Variables variables, int httpCode,
            String httpMsg, String uniqueName) {
        String actualValue = null;

        if (item.getKey().equalsIgnoreCase("HTTPRESPONSECODE")) {
            actualValue = "" + httpCode;
        } else if (item.getKey().equalsIgnoreCase("HTTPRESPONSEMESSAGE")) {
            actualValue = httpMsg;
        }

        boolean result = this.evaluateResult(actualValue, item.getValue(), item.getCondition(),
                variables);
        if (result) {
            return TankConstants.HTTP_CASE_PASS;
        }
        String msg = "Failed http validation: value = " + actualValue;
        LOG.error(LogUtil.getLogMessage(item.toString() + " " + msg, LogEventType.Validation, LoggingProfile.VERBOSE));
        tsc.addError(new ErrorContainer("HTTP_CODE", original, item, msg));
        return TankConstants.HTTP_CASE_FAIL;
    }

    /**
     * Validate an item against the response header
     * 
     * @param item
     *            The validation item
     * @return TRUE if matches; FALSE otherwise
     */
    private String validateHeader(ValidationData original, ValidationData item, Variables variables,
            BaseResponse reqResponse, String uniqueName) {
        String actualValue = reqResponse.getHttpHeader(item.getKey());
        boolean result = this.evaluateResult(actualValue, item.getValue(), item.getCondition(),
                variables);
        if (result) {
            return TankConstants.HTTP_CASE_PASS;
        }
        String msg = "Failed header validation: header value = " + actualValue;
        LOG.error(LogUtil.getLogMessage(item.toString() + " " + msg, LogEventType.Validation, LoggingProfile.VERBOSE));
        tsc.addError(new ErrorContainer("HEADER", original, item, msg));
        return TankConstants.HTTP_CASE_FAIL;
    }

    /**
     * Validate an item against the response body
     * 
     * @param item
     *            The validation item
     * @return TRUE if matches; FALSE otherwise
     */
    private String validateBody(ValidationData original, ValidationData item, Variables variables,
            BaseResponse reqResponse, String uniqueName) {
        String actualValue = ValidationUtil.isFunction(item.getKey())
                ? FunctionHandler.executeFunction(item.getKey(), variables, reqResponse.getResponseBody())
                : reqResponse.getValue(item.getKey());
        LOG.debug("Body compare actual value: " + actualValue);
        boolean result = evaluateResult(actualValue, item.getValue(), item.getCondition(),
                variables);
        if (result) {
            return TankConstants.HTTP_CASE_PASS;
        }
        String msg = "Failed body validation: body value = " + actualValue;
        LOG.error(LogUtil.getLogMessage("Validation Failed: " + item.toString() + " " + msg, LogEventType.Validation,
                LoggingProfile.VERBOSE));
        tsc.addError(new ErrorContainer("BODY", original, item, msg));
        return TankConstants.HTTP_CASE_FAIL;
    }

    /**
     * Validate an item against the cookies
     * 
     * @param item
     *            The validation item
     * @param item
     * @return TRUE if matches; FALSE otherwise
     */
    private String validateCookie(ValidationData original, ValidationData item, Variables variables,
            BaseResponse reqResponse, String uniqueName) {
        String actualValue = reqResponse.getCookie(item.getKey());
        LOG.debug("Cookie compare actual value: " + actualValue);
        boolean result = evaluateResult(actualValue, item.getValue(), item.getCondition(),
                variables);
        if (result) {
            return TankConstants.HTTP_CASE_PASS;
        }
        String msg = "Failed cookie validation: cookie value = " + actualValue;
        LOG.error(LogUtil.getLogMessage(item.toString() + " " + msg, LogEventType.Validation, LoggingProfile.VERBOSE));
        tsc.addError(new ErrorContainer("COOKIE", original, item, msg));
        return TankConstants.HTTP_CASE_FAIL;
    }

    /**
     * Evaluate the validation information
     * 

     * @param actualValue
     *            The actual value from the response
     * @param expectedValue
     *            The expected value
     * @param condition
     *            The condition
     * @param variables
     * @return TRUE if matches; FALSE otherwise
     */
    private boolean evaluateResult(String actualValue, String expectedValue, String condition,
            Variables variables) {
        if (condition == null) {
            return false;
        }

        boolean testResult = true;
        expectedValue = processVariable(variables, expectedValue);
        expectedValue = processFunction(expectedValue, variables);
        expectedValue = variables.evaluate(expectedValue);

        ValidationType validationType = ValidationType.getValidationType(condition);

        if (validationType == ValidationType.empty) { // Process EMPTY
            testResult = StringUtils.isEmpty(actualValue);
        } else if (validationType == ValidationType.notempty) { // Process NOTEMPTY
            testResult = !StringUtils.isEmpty(actualValue);
        } else if (validationType == ValidationType.equals) { // Process Equals
            testResult = expectedValue.equalsIgnoreCase(actualValue);
        } else if (validationType == ValidationType.equalsany) {
            testResult = equalsAny(actualValue, expectedValue);
        } else if (validationType == ValidationType.notequals) { // Process Equals
            testResult = !expectedValue.equalsIgnoreCase(actualValue);
        } else if (validationType == ValidationType.contains) { // Process Equals
            testResult = !StringUtils.isEmpty(actualValue)
                    && actualValue.toLowerCase().contains(expectedValue.toLowerCase());
        } else if (validationType == ValidationType.doesnotcontain) { // Process Equals
            testResult = actualValue == null || !actualValue.toLowerCase().contains(expectedValue.toLowerCase());
        } else if (validationType == ValidationType.lessthan) { // Process less than
            testResult = actualValue != null && compare(actualValue, expectedValue) < 0;
        } else if (validationType == ValidationType.greaterthan) { // Process greater than
            testResult = actualValue != null && compare(actualValue, expectedValue) > 0;
        } else {
            testResult = false;
        }
        return testResult;
    }

    private boolean equalsAny(String actualValue, String expectedValue) {
        if (actualValue == null || expectedValue == null) {
            return false;
        }
        for (String candidate : expectedValue.split("\\Q" + EQUALS_ANY_DELIMITER + "\\E", -1)) {
            if (candidate.equalsIgnoreCase(actualValue)) {
                return true;
            }
        }
        return false;
    }

    private int compare(String actualValue, String expected) {
        if (NumberUtils.isCreatable(actualValue) && NumberUtils.isCreatable(expected)) {
            Double a = NumberUtils.toDouble(actualValue);
            Double e = NumberUtils.toDouble(expected);
            return a.compareTo(e);
        }
        return actualValue.compareTo(expected);
    }
}
