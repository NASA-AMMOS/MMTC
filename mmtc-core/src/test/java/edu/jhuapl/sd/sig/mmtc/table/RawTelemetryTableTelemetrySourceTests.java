package edu.jhuapl.sd.sig.mmtc.table;

import edu.jhuapl.sd.sig.mmtc.app.MmtcException;
import edu.jhuapl.sd.sig.mmtc.correlation.config.TimeCorrelationCliInputConfig;
import edu.jhuapl.sd.sig.mmtc.correlation.config.TimeCorrelationRunConfig;
import edu.jhuapl.sd.sig.mmtc.filter.TimeCorrelationFilter;
import edu.jhuapl.sd.sig.mmtc.filter.ValidFilter;
import edu.jhuapl.sd.sig.mmtc.tlm.FrameSample;
import edu.jhuapl.sd.sig.mmtc.tlm.RawTelemetryTableTelemetrySource;
import edu.jhuapl.sd.sig.mmtc.tlm.persistence.cache.TelemetryCache;
import edu.jhuapl.sd.sig.mmtc.util.TimeConvert;
import edu.jhuapl.sd.sig.mmtc.util.TimeConvertException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.OffsetDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assertions.fail;
import static org.mockito.Mockito.*;

public class RawTelemetryTableTelemetrySourceTests {
    private TimeCorrelationRunConfig config;
    private RawTelemetryTableTelemetrySource tableTlmSource;

    void loadConfigAndTlmSource(String[] args, String rawTlmTablePath) throws Exception {
        config = spy(new TimeCorrelationRunConfig(new TimeCorrelationCliInputConfig(args)));
        when(config.getString("telemetry.source.plugin.rawTlmTable.tableFile.path")).thenReturn(rawTlmTablePath);

        try {
            tableTlmSource = new RawTelemetryTableTelemetrySource();
            tableTlmSource.applyConfiguration(config);
        } catch (Exception e) {
            fail("Failed to configure RawTelemetryTable", e);
        }
    }

    void loadSpice() {
        try {
            TimeConvert.loadSpiceLib();
            TimeConvert.loadSpiceKernels(config.getKernelsToLoad());
        }
        catch (TimeConvertException | MmtcException ex) {
            fail("Unable to load SPICE files. " + ex);
        }
    }

    @Test
    void testGetSamplesEmpty() throws Exception {
        loadConfigAndTlmSource(
                new String[] {"2006-01-20T01:00:00.000Z", "2006-01-20T10:00:00.000Z"},
                "src/test/resources/tables/RawTelemetryTable_NH_empty.csv"
        );

        try {
            List<FrameSample> samples = tableTlmSource.getSamplesInRange(config.getResolvedTargetSampleErtRange().get().getStart(), config.getResolvedTargetSampleErtRange().get().getStop());
            assertEquals(0, samples.size());
        }
        catch (MmtcException ex) {
            fail("Error getting samples in range." + ex);
        }
    }

    @Test
    void testGetSamplesOneInRange() throws Exception {
        loadConfigAndTlmSource(
                new String[]{"2006-01-20T01:00:00.000Z", "2006-01-20T01:30:00.000Z"},
                "src/test/resources/tables/RawTelemetryTable_NH_one.csv"
        );
        loadSpice();

        try {
            List<FrameSample> samples = tableTlmSource.getSamplesInRange(config.getResolvedTargetSampleErtRange().get().getStart(), config.getResolvedTargetSampleErtRange().get().getStop());
            assertEquals(1, samples.size());
            TimeConvert.unloadSpiceKernels();
        }
        catch (MmtcException ex) {
            fail("Error getting samples in range. " + ex);
        }
    }

    @Test
    void testGetSamplesOneOutOfRange() throws Exception {
        loadConfigAndTlmSource(
                new String[] {"2006-01-20T02:00:00.000Z", "2006-01-20T03:00:00.000Z"},
                "src/test/resources/tables/RawTelemetryTable_NH_one.csv"
        );
        loadSpice();

        try {
            List<FrameSample> samples = tableTlmSource.getSamplesInRange(config.getResolvedTargetSampleErtRange().get().getStart(), config.getResolvedTargetSampleErtRange().get().getStop());
            assertEquals(0, samples.size());
            TimeConvert.unloadSpiceKernels();
        }
        catch (MmtcException ex) {
            fail("Error getting samples in range. " + ex);
        }
    }

    @Test
    void testGetSamplesSomeInRange() throws Exception {
        loadConfigAndTlmSource(
                new String[] {"2006-01-20T01:00:00.000Z", "2006-01-20T10:00:00.000Z"},
                "src/test/resources/tables/RawTelemetryTable_NH_some.csv"
        );
        loadSpice();

        try {
            List<FrameSample> samples = tableTlmSource.getSamplesInRange(config.getResolvedTargetSampleErtRange().get().getStart(), config.getResolvedTargetSampleErtRange().get().getStop());
            assertTrue(samples.size() >= config.getSamplesPerSet());
            TimeConvert.unloadSpiceKernels();
        }
        catch (MmtcException ex) {
            fail("Error getting samples in range. " + ex);
        }
    }

    @Test
    void testReplayNewHorizonsCache(@TempDir Path tempDir) throws Exception {
        String[] args = {"2017-01-07T00:00:00Z", "2017-01-10T00:00:00Z"};
        loadConfigAndTlmSource(args, "src/test/resources/tables/RawTelemetryTable_NH_reformatted.csv");
        loadSpice();
        try {
            OffsetDateTime start = OffsetDateTime.parse(args[0]);
            OffsetDateTime stop = OffsetDateTime.parse(args[1]);
            Path cache = tempDir.resolve("mission telemetry.sqlite");
            List<FrameSample> expected = tableTlmSource.getSamplesInRange(start, stop);
            assertEquals(24, expected.size());
            TelemetryCache writer = new TelemetryCache(tableTlmSource, cache);

            loadConfigAndTlmSource(args, cache.toString());
            when(config.getBoolean("telemetry.source.plugin.rawTlmTable.readFromCache", false)).thenReturn(true);
            assertTrue(tableTlmSource.getSamplesInRange(start, stop).isEmpty());
            writer.getSamplesInRange(start, stop);
            byte[] original = Files.readAllBytes(cache);

            assertEquals(expected, tableTlmSource.getSamplesInRange(start.minusDays(1), stop.plusDays(1)));
            assertTrue(tableTlmSource.getSamplesInRange(stop, stop.plusDays(1)).isEmpty());
            assertArrayEquals(original, Files.readAllBytes(cache));
        } finally {
            TimeConvert.unloadSpiceKernels();
        }
    }

    @Test
    void testMissingAndInvalidCache(@TempDir Path tempDir) throws Exception {
        Path cache = tempDir.resolve("telemetry.sqlite");
        loadConfigAndTlmSource(new String[]{"2017-001T00:00:00Z", "2017-002T00:00:00Z"}, cache.toString());
        when(config.getBoolean("telemetry.source.plugin.rawTlmTable.readFromCache", false)).thenReturn(true);
        OffsetDateTime start = config.getResolvedTargetSampleErtRange().get().getStart();
        assertThrows(IllegalArgumentException.class, () -> tableTlmSource.getSamplesInRange(start, start));
        assertThrows(MmtcException.class, () -> tableTlmSource.getSamplesInRange(start, start.plusDays(1)));
        assertFalse(Files.exists(cache));
        Files.createFile(cache);
        assertThrows(MmtcException.class, () -> tableTlmSource.getSamplesInRange(start, start.plusDays(1)));
        Files.write(cache, new byte[100]);
        assertThrows(MmtcException.class, () -> tableTlmSource.getSamplesInRange(start, start.plusDays(1)));
    }

    @Test
    void testValidFilterRequiresCacheInput() throws Exception {
        loadConfigAndTlmSource(new String[]{"2017-001T00:00:00Z", "2017-002T00:00:00Z"}, "src/test/resources/tables/RawTelemetryTable_NH_empty.csv");
        Map<String, TimeCorrelationFilter> enabledFilters = new HashMap<>();
        enabledFilters.put(TimeCorrelationRunConfig.VALID_FILTER, new ValidFilter());
        when(config.getFilters()).thenReturn(enabledFilters);

        assertThrows(MmtcException.class, () -> tableTlmSource.checkCorrelationConfiguration(config));

        when(config.getBoolean("telemetry.source.plugin.rawTlmTable.readFromCache", false)).thenReturn(true);
        assertDoesNotThrow(() -> tableTlmSource.checkCorrelationConfiguration(config));
    }
}
