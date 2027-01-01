/* *********************************************************************
 * This Original Work is copyright of 51 Degrees Mobile Experts Limited.
 * Copyright 2027 51 Degrees Mobile Experts Limited, Davidson House,
 * Forbury Square, Reading, Berkshire, United Kingdom RG1 3EU.
 *
 * This Original Work is licensed under the European Union Public Licence
 * (EUPL) v.1.2 and is subject to its terms as set out below.
 *
 * If a copy of the EUPL was not distributed with this file, You can obtain
 * one at https://opensource.org/licenses/EUPL-1.2.
 *
 * The 'Compatible Licences' set out in the Appendix to the EUPL (as may be
 * amended by the European Commission) shall be deemed incompatible for
 * the purposes of the Work and the provisions of the compatibility
 * clause in Article 5 of the EUPL shall not apply.
 *
 * If using the Work as, or as part of, a network application, by
 * including the attribution notice(s) required under Article 5 of the EUPL
 * in the end user terms of the application under an appropriate heading,
 * such notice(s) shall fulfill the requirements of that article.
 * ********************************************************************* */


package fiftyone.pipeline.engines.fiftyone.data;

import com.sun.net.httpserver.HttpServer;
import fiftyone.common.wrappers.io.FileWrapperFactory;
import fiftyone.pipeline.engines.configuration.DataFileConfiguration;
import fiftyone.pipeline.engines.configuration.DataFileConfigurationDefault;
import fiftyone.pipeline.engines.flowelements.OnPremiseAspectEngine;
import fiftyone.pipeline.engines.services.DataUpdateService.AutoUpdateStatus;
import fiftyone.pipeline.engines.services.DataUpdateServiceDefault;
import fiftyone.pipeline.engines.services.HttpClientDefault;
import fiftyone.pipeline.engines.services.update.FutureFactory;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.mockito.invocation.Invocation;
import org.slf4j.Logger;

import java.io.IOException;
import java.io.OutputStream;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * A check for a data update with more than one license key, sent with the
 * 51Degrees URL formatter to a server in this process.
 */
public class SeveralLicenseKeysUpdateTests {

    private static final String KEY = "TESTKEYNOTREALABCDEFGHIJ1234";
    private static final String OTHER_KEY = "OTHERTESTKEYNOTREALXYZ5678";
    private static final String REST = "&Download=True&Type=HashV41";
    private static final byte[] DATA =
        "new data".getBytes(StandardCharsets.UTF_8);

    /**
     * The query of each request the server received, in order.
     */
    private final List<String> requests =
        Collections.synchronizedList(new ArrayList<String>());
    private HttpServer server;
    private String address;
    private Logger logger;
    private DataUpdateServiceDefault service;
    private OnPremiseAspectEngine<?, ?> engine;

    @BeforeEach
    public void init() throws IOException {
        server = HttpServer.create(
            new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        address = "http://127.0.0.1:" + server.getAddress().getPort() +
            "/download";
        server.createContext("/download", exchange -> {
            requests.add(exchange.getRequestURI().getRawQuery());
            exchange.sendResponseHeaders(200, DATA.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(DATA);
            }
        });
        server.start();

        logger = mock(Logger.class);
        when(logger.isDebugEnabled()).thenReturn(true);
        when(logger.isInfoEnabled()).thenReturn(true);
        when(logger.isWarnEnabled()).thenReturn(true);
        when(logger.isErrorEnabled()).thenReturn(true);
        service = new DataUpdateServiceDefault(
            logger,
            new HttpClientDefault(),
            mock(FileWrapperFactory.class),
            mock(FutureFactory.class));

        DataFileConfiguration config = new DataFileConfigurationDefault();
        config.setDataUpdateUrl(address);
        config.setDataUpdateLicenseKeys(Arrays.asList(KEY, OTHER_KEY));
        config.setUrlFormatter(new FiftyOneUrlFormatter());
        config.setVerifyModifiedSince(false);
        config.setVerifyMd5(false);
        config.setDecompressContent(false);
        config.setFileSystemWatcherEnabled(false);
        config.setAutomaticUpdatesEnabled(false);
        FiftyOneDataFileDefault file = new FiftyOneDataFileDefault();
        file.setConfiguration(config);
        file.setDataUpdateDownloadType("HashV41");
        engine = mock(OnPremiseAspectEngine.class);
        when(engine.getDataFileMetaData()).thenReturn(file);
        file.setEngine(engine);
    }

    @AfterEach
    public void stop() {
        server.stop(0);
    }

    @Test
    public void Check_ReachesTheServerAndAppliesTheData() {
        AutoUpdateStatus status = service.checkForUpdate(engine);

        assertEquals(AutoUpdateStatus.AUTO_UPDATE_SUCCESS, status, logged());
        assertEquals(Collections.singletonList(
            "LicenseKeys=" + KEY + "%7C" + OTHER_KEY + REST), requests);
        verify(engine).refreshData(any(), eq(DATA));
    }

    /**
     * Everything passed to the logger, at every level, with the stack trace
     * of each error.
     */
    private String logged() {
        StringBuilder text = new StringBuilder();
        for (Invocation invocation :
            Mockito.mockingDetails(logger).getInvocations()) {
            for (Object argument : invocation.getArguments()) {
                if (argument instanceof Throwable) {
                    StringWriter trace = new StringWriter();
                    ((Throwable) argument).printStackTrace(
                        new PrintWriter(trace));
                    text.append(trace);
                } else {
                    text.append(argument);
                }
                text.append(' ');
            }
            text.append('\n');
        }
        return text.toString();
    }
}
