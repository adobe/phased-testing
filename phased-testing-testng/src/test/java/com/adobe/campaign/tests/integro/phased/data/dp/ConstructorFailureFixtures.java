/*
 * Copyright 2022 Adobe
 * All Rights Reserved.
 *
 * NOTICE: Adobe permits you to use, modify, and distribute this file in
 * accordance with the terms of the Adobe license agreement accompanying
 * it.
 */
package com.adobe.campaign.tests.integro.phased.data.dp;

import org.testng.annotations.DataProvider;
import org.testng.annotations.Test;

public class ConstructorFailureFixtures {
    @Test(dataProvider = "constructorData")
    public static class ProviderWithoutDefaultConstructor {
        public ProviderWithoutDefaultConstructor(String value) {
        }

        @DataProvider(name = "constructorData")
        public Object[][] data() {
            return new Object[][] { { "unused" } };
        }
    }

    @Test(dataProvider = "constructorData")
    public static class ProviderWithPrivateConstructor {
        private ProviderWithPrivateConstructor() {
        }

        @DataProvider(name = "constructorData")
        public Object[][] data() {
            return new Object[][] { { "unused" } };
        }
    }

    @Test(dataProvider = "constructorData")
    public static class ProviderWithThrowingConstructor {
        public ProviderWithThrowingConstructor() {
            throw new IllegalStateException("constructor failure");
        }

        @DataProvider(name = "constructorData")
        public Object[][] data() {
            return new Object[][] { { "unused" } };
        }
    }
}
