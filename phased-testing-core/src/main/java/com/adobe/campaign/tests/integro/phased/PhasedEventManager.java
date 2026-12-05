/*
 * Copyright 2022 Adobe
 * All Rights Reserved.
 *
 * NOTICE: Adobe permits you to use, modify, and distribute this file in
 * accordance with the terms of the Adobe license agreement accompanying
 * it.
 */
package com.adobe.campaign.tests.integro.phased;

import com.adobe.campaign.tests.integro.phased.exceptions.PhasedTestConfigurationException;
import com.adobe.campaign.tests.integro.phased.exceptions.PhasedTestException;
import com.adobe.campaign.tests.integro.phased.exceptions.PhasedTestingEventException;
import com.adobe.campaign.tests.integro.phased.utils.ClassPathParser;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.testng.ITestResult;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class PhasedEventManager {
    private static final Logger log = LogManager.getLogger();

    private static ExecutorService eventExecutor = null;

    /**
     * Returns the declared event.  if declared on the method. The declarations have the following precedence:
     * <ol>
     *  <li>Declaration in @PhaseEvent</li>
     *  <li>Declaration in @PhasedTest</li>
     *  <li>When the property MUTATIONAL.EVENTS.NONINTERRUPTIVE is set</li>
     * </ol>Null is returned if no such declaration is present.
     * @param in_method The method we are examining
     * @return The event that is declared on the method. Null if there is no event declared for the method
     */
    public static String fetchApplicableEvent(Method in_method) {
        if (!PhasedTestManager.isPhasedTest(in_method) ) {
            return null;
        }
/*
        if (in_method.isAnnotationPresent(PhaseEvent.class) && (
                in_method.getDeclaredAnnotation(PhaseEvent.class).eventClasses().length > 0)) {
            return in_method.getDeclaredAnnotation(PhaseEvent.class).eventClasses()[0];
        }

*/
        if (PhasedTestManager.isPhasedTestWithEvent(in_method.getDeclaringClass())) {
            if (in_method.isAnnotationPresent(PhaseEvent.class)) {
                //if the event is declared on the Event annotation it gets precedence
                if (in_method.getDeclaredAnnotation(PhaseEvent.class).eventClasses().length > 0) {
                    return in_method.getDeclaredAnnotation(PhaseEvent.class).eventClasses()[0];
                } else if (in_method.getDeclaringClass().getDeclaredAnnotation(PhasedTest.class).eventClasses().length
                        > 0) {
                    return in_method.getDeclaringClass().getDeclaredAnnotation(PhasedTest.class).eventClasses()[0];
                } else {
                    return ConfigValueHandlerPhased.EVENTS_NONINTERRUPTIVE.fetchValue();
                }
            } else {
                return null;
            }
            //Otherwise it is the event on the class
            //otherwise it is the passed event
            /*
            return in_method.getDeclaredAnnotation(PhaseEvent.class).eventClasses().length > 0 ?
                    in_method.getDeclaredAnnotation(PhaseEvent.class).eventClasses()[0] :
                    ConfigValueHandlerPhased.EVENTS_NONINTERRUPTIVE.fetchValue();

             */
        }
        else if (in_method.getDeclaringClass().isAnnotationPresent(PhasedTest.class) && in_method.getDeclaringClass().getDeclaredAnnotation(PhasedTest.class).eventClasses().length > 0) {
            return in_method.getDeclaringClass().getDeclaredAnnotation(PhasedTest.class).eventClasses()[0];
        } else if (ConfigValueHandlerPhased.EVENT_TARGET.isSet()) {
            return PhasedTestManager.isPhasedTestTargetOfEvent(in_method) ? ConfigValueHandlerPhased.EVENTS_NONINTERRUPTIVE.fetchValue() : null;
        } else if (ConfigValueHandlerPhased.EVENTS_NONINTERRUPTIVE.isSet()) {
            return ConfigValueHandlerPhased.EVENTS_NONINTERRUPTIVE.fetchValue();
        }
        return null;
    }

    protected static enum EventMode {START, END};

    static Map<String, NonInterruptiveEvent> events = new HashMap<>();


    private static List<PhasedEventLogEntry> eventLogs = new ArrayList();

    /**
     * Used for logging events
     *
     * @param in_eventMode       The mode of the event. If it is starting or finishing.
     * @param in_event           The event that is logged
     * @param in_onAccountOfStep The step responsable for the event
     */
    static void logEvent(EventMode in_eventMode, String in_event, String in_onAccountOfStep) {
        eventLogs.add(new PhasedEventLogEntry(in_eventMode, in_event, in_onAccountOfStep));
    }

    /**
     * This method starts the given event for the given step.
     *
     * @param in_event           The event that is logged
     * @param in_onAccountOfStep The step responsible for the event
     * @return The Non-Interruptive Event that is started by this call
     */
    protected static NonInterruptiveEvent startEvent(String in_event, String in_onAccountOfStep) {
        //Lazy load the service when needed
        if (eventExecutor == null) {
            eventExecutor = Executors.newSingleThreadExecutor();
        }
        log.info("Starting event {} for step {}.",in_event,in_onAccountOfStep);
        NonInterruptiveEvent nie = instantiateClassFromString(in_event);
        logEvent(EventMode.START, in_event, in_onAccountOfStep);
        events.put(in_onAccountOfStep, nie);
        nie.threadFuture = eventExecutor.submit(nie);
        while (nie.getState().equals(NonInterruptiveEvent.states.DEFINED)) {
            try {
                Thread.sleep(1);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new RuntimeException(e);
            }
        }

        if (nie.getState().equals(NonInterruptiveEvent.states.FAILURE)) {
            log.error("Event Exception : The event {} for step {} caused an exception during start.", in_event, in_onAccountOfStep);
            try {
                nie.threadFuture.get();
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                log.error("Interrupted while waiting for event {} for step {} to start.", in_event, in_onAccountOfStep, ex);
            } catch (ExecutionException ex) {
                log.error("The event {} for step {} caused an exception during start.", in_event, in_onAccountOfStep, ex.getCause());
            }
        }

        //NON_INTERRUPTIVE 23
        if (ExecutionMode.NON_INTERRUPTIVE.fetchBehavior().startsWith("2")) {
            log.info("Forcing Event End {} BEFORE step {} has started.", in_event, in_onAccountOfStep);
            performWaitTillStarted(in_event, in_onAccountOfStep, nie);
        }
        return nie;
    }

    private static NonInterruptiveEvent instantiateClassFromString(String in_event) {
        NonInterruptiveEvent nie = null;

        try {
            Class<?> eventClass = Class.forName(in_event);

            if (!NonInterruptiveEvent.class.isAssignableFrom(eventClass)) {
                throw new PhasedTestConfigurationException("The given event "+in_event+ " should be a sub-class of the abstract class "+NonInterruptiveEvent.class.getTypeName()+".");
            }
            nie = (NonInterruptiveEvent) eventClass.getDeclaredConstructor().newInstance();
        } catch (IllegalAccessException | InstantiationException | NoSuchMethodException | InvocationTargetException e) {

            throw new PhasedTestConfigurationException("We have had a problem instantiating the event "+in_event+".", e);
        } catch (ClassNotFoundException e) {
            throw new PhasedTestConfigurationException("The given event class "+in_event+" could not be found.", e);
        }
        return nie;
    }

    /**
     * This method finished the given event for the given step.
     *
     * @param in_event           The event that is logged
     * @param in_onAccountOfStep The step responsible for the event
     * @return The NonInterruptive Event that is started by this call
     */
    protected static NonInterruptiveEvent finishEvent(String in_event, String in_onAccountOfStep) {
        log.info("Finishing event {} for step {}.", in_event, in_onAccountOfStep);
        NonInterruptiveEvent l_activeEvent = events.get(in_onAccountOfStep);
        if (l_activeEvent == null) {
            throw new PhasedTestException("No event of the type "+in_event+" was stored for the test step "+in_onAccountOfStep);
        }

        try {
            if (Class.forName(in_event) != l_activeEvent.getClass()) {
                throw new PhasedTestException("The given class "+in_event+" does not exist.");
            }
        } catch (ClassNotFoundException e) {
            throw new PhasedTestConfigurationException("Class "+in_event+" not found.",e);
        }

        //if (Phases.NON_INTERRUPTIVE.fetchType().startsWith("3")) {
        //    log.info("Forcing Event End {} AFTER step {} has finished.", in_event, in_onAccountOfStep);
        performWaitTillStarted(in_event, in_onAccountOfStep, l_activeEvent);
        //}

        if (!l_activeEvent.isFinished()) {
            throw new PhasedTestingEventException("This event did not finish as expected.");
        }

        l_activeEvent.state = NonInterruptiveEvent.states.FINISHED;
        log.info("Event {} for step {} has finished.", in_event, in_onAccountOfStep);

        if (!l_activeEvent.threadFuture.isDone()) {
            log.error("The event {} for step {} did not finish as expected. Cancelling the event.", in_event, in_onAccountOfStep);
            l_activeEvent.threadFuture.cancel(true);
        }

        logEvent(EventMode.END, in_event, in_onAccountOfStep);
        performTearDown(in_event, in_onAccountOfStep, l_activeEvent);
        return l_activeEvent;
    }

    private static void performWaitTillStarted(String in_event, String in_onAccountOfStep, NonInterruptiveEvent nie) {
        try {
            nie.waitTillStarted();
        } catch (Exception e) {
            log.error("The waitTillStarted method for event {} caused an exception in the context of step {}.",
                    in_event, in_onAccountOfStep, e);
            nie.threadFuture.cancel(true);
        }
    }

    private static void performTearDown(String in_event, String in_onAccountOfStep, NonInterruptiveEvent l_activeEvent) {
        try {
        l_activeEvent.tearDownEvent();
        } catch (Exception e) {
            log.error("The tearDownEvent method for event {} caused an exception of type {} in the context of step {}.",
                    in_event, e.getCause(), in_onAccountOfStep, e);
            l_activeEvent.threadFuture.cancel(true);
        }
    }

    public static List<PhasedEventLogEntry> getEventLogs() {
        return eventLogs;
    }

    /**
     * resets the events. Mostly used for testing
     */
    static void resetEvents() {
        events = new HashMap<>();
        eventLogs = new ArrayList();
    }

    public static Map<String, NonInterruptiveEvent> getEvents() {
        return events;
    }

    /**
     * Extracts the event for a given method. The choice of the event is based on where the event is declared.
     * @param in_testResult A result object for a test containing the annotation {@link PhaseEvent}
     * @return An event that can be executed with this method. Null if no event is applicable
     */
    protected static String fetchEvent(ITestResult in_testResult) {
        Method l_currentMethod = in_testResult.getMethod().getConstructorOrMethod().getMethod();
        //l_currentMethod.getParameters()
        //Use Phase Context instead
        String l_currentShuffleGroup = in_testResult.getParameters()[0].toString();

        return fetchEvent(l_currentMethod, l_currentShuffleGroup);
    }

    /**
     * Extracts the event for a given method. The choice of the event is based on where the event is declared.
     * @param in_currentMethod A result object for a test containing the annotation {@link PhaseEvent}
     * @param in_currentShuffleGroup The current shuffle group
     * @return An event that can be executed with this method. Null if no event is applicable
     */
    protected static String fetchEvent(Method in_currentMethod, String in_currentShuffleGroup) {
        if (PhasedTestManager.isPhasedTestSingleMode(in_currentMethod)) {
            //Check if the current method is subject to event
            return fetchApplicableEvent(in_currentMethod);

        } else {

            int l_currentShuffleGroupNr = PhasedTestManager.asynchronousExtractIndex(in_currentShuffleGroup, true);

            int l_currentStep = PhasedTestManager.getMethodMap().get(ClassPathParser.fetchFullName(in_currentMethod)).methodOrderInExecution;

            if (l_currentStep  == l_currentShuffleGroupNr) {
                return fetchApplicableEvent(in_currentMethod);
            }
            return null;
        }
    }

    public static ExecutorService getEventExecutor() {
        return eventExecutor;
    }

    public static void stopEventExecutor() {
        if (eventExecutor != null) {
            eventExecutor.shutdown();
        }
        eventExecutor = null;

    }


}
