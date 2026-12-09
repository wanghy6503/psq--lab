package poc.cli;

import com.zaxxer.hikari.HikariDataSource;
import picocli.CommandLine;
import picocli.CommandLine.Command;
import picocli.CommandLine.Option;
import poc.datagen.DatasetSpec;
import poc.datagen.Datasets;
import poc.datagen.VerifyResult;
import poc.db.Db;
import poc.infra.Cluster;
import poc.infra.Json;

import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.Callable;

/** Deterministic synthetic data: generate files, COPY them into the primary site, verify by hash. */
@Command(name = "dataset", description = "Deterministic synthetic datasets.",
        subcommands = {DatasetCmd.Generate.class, DatasetCmd.Load.class, DatasetCmd.Verify.class})
final class DatasetCmd {

    abstract static class Base implements Callable<Integer> {
        @CommandLine.Spec
        CommandLine.Model.CommandSpec spec;
        @Option(names = "--scale", defaultValue = "oracle",
                description = "'oracle' (1k hand-specified edge cases) or a customer count such as 100k. Default: ${DEFAULT-VALUE}")
        String scale;
        @Option(names = "--seed", defaultValue = "20261207", description = "Generator seed. Default: ${DEFAULT-VALUE}")
        long seed;
        @Option(names = "--workers", defaultValue = "4", description = "Parallel workers. Default: ${DEFAULT-VALUE}")
        int workers;
        @Option(names = "--comparison-models", description = "Also generate the envelope and typed comparison models.")
        boolean comparisonModels;

        Main root() {
            return (Main) spec.parent().parent().userObject();
        }

        DatasetSpec datasetSpec() {
            DatasetSpec s = "oracle".equalsIgnoreCase(scale) ? DatasetSpec.oracle(seed) : DatasetSpec.correlated(seed, parseScale(scale));
            return s.withComparisonModels(comparisonModels);
        }

        Path dir(DatasetSpec s) {
            return root().homeRef().workDir("datasets/" + s.datasetId());
        }

        List<String> hosts(Cluster c) {
            return c.inventory().names(c.inventory().primarySite(), "pg");
        }

        void record(DatasetSpec s, String name, Object result) {
            Json.writeFile(dir(s).resolve(name), result);
            Path out = root().homeRef().exportDir("datasets/" + s.datasetId());
            if (out != null) {
                Json.writeFile(out.resolve(name), result);
            }
            System.out.println(Json.write(result));
        }
    }

    static int parseScale(String s) {
        String v = s.toLowerCase(Locale.ROOT).strip();
        if (v.endsWith("k")) {
            return Integer.parseInt(v.substring(0, v.length() - 1)) * 1_000;
        }
        if (v.endsWith("m")) {
            return Integer.parseInt(v.substring(0, v.length() - 1)) * 1_000_000;
        }
        return Integer.parseInt(v);
    }

    @Command(name = "generate", description = "Write the dataset files and manifest (expected row counts and hashes).")
    static final class Generate extends Base {
        @Override
        public Integer call() {
            DatasetSpec s = datasetSpec();
            Main.log("generating dataset " + s.datasetId());
            record(s, "generate-result.json", Datasets.generate(s, dir(s), workers));
            return 0;
        }
    }

    @Command(name = "load", description = "COPY the generated files into the primary site; chunks already loaded are skipped.")
    static final class Load extends Base {
        @Override
        public Integer call() {
            DatasetSpec s = datasetSpec();
            Cluster c = root().cluster();
            c.prepareEngine();
            try (HikariDataSource ds = Db.pool(hosts(c), Db.DATABASE, "ecif_loader", workers + 1, "dataset-load")) {
                Main.log("loading dataset " + s.datasetId());
                record(s, "load-result.json", Datasets.load(s, dir(s), ds, workers));
            }
            return 0;
        }
    }

    @Command(name = "verify", description = "Recompute row counts and semantic hashes in the database and compare with the manifest.")
    static final class Verify extends Base {
        @Override
        public Integer call() {
            DatasetSpec s = datasetSpec();
            Cluster c = root().cluster();
            c.prepareEngine();
            // Whole-table hashing is batch work: the read-only role keeps its short interactive statement
            // timeout everywhere else, and only these sessions lift it.
            try (HikariDataSource ds = Db.pool(hosts(c), Db.DATABASE, "ecif_ro", 2, "dataset-verify", "set statement_timeout = '30min'")) {
                VerifyResult v = Datasets.verify(s, dir(s), ds);
                record(s, "verify-result.json", v);
                Main.log("dataset " + s.datasetId() + (v.matched() ? " matches" : " DOES NOT match") + " its manifest");
                return v.matched() ? 0 : 1;
            }
        }
    }
}
