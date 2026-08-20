package org.testcontainers.jooq.codegen;

import org.gradle.api.Plugin;
import org.gradle.api.Project;
import org.gradle.api.file.DirectoryProperty;
import org.gradle.api.provider.Property;
import org.gradle.api.tasks.Input;
import org.gradle.api.tasks.Optional;
import org.gradle.api.tasks.OutputDirectory;
import org.gradle.api.tasks.TaskAction;
import org.testcontainers.jooq.codegen.database.DatabaseProps;
import org.testcontainers.jooq.codegen.datasource.TargetDatasource;
import org.testcontainers.jooq.codegen.jooq.JooqGenerator;
import org.testcontainers.jooq.codegen.jooq.JooqProps;
import org.testcontainers.jooq.codegen.migration.runner.FlywayRunner;
import org.testcontainers.jooq.codegen.migration.runner.LiquibaseRunner;
import org.testcontainers.jooq.codegen.migration.runner.MigrationRunner;
import org.testcontainers.jooq.codegen.migration.runner.RunnerProperties;

import com.google.common.base.Charsets;
import com.google.common.hash.Hashing;

import java.io.File;
import java.io.IOException;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

import static org.testcontainers.jooq.codegen.util.OptionalUtils.bothPresent;

/**
 * Gradle plugin for jOOQ code generation using Testcontainers.
 */
public class GradlePlugin implements Plugin<Project> {

    @Override
    public void apply(Project project) {
        // Create extension for configuration
        project.getExtensions().create("testcontainersJooqCodegen", TestcontainersJooqCodegenExtension.class, project);
        
        // Register the task
        project.getTasks().register("generateJooq", GenerateJooqTask.class, task -> {
            task.setGroup("jOOQ");
            task.setDescription("Generates jOOQ classes using Testcontainers");
            
            // Set default output directory
            task.getOutputDir().convention(project.getLayout().getBuildDirectory().dir("generated-src/jooq"));
            
            // Configure task from extension
            TestcontainersJooqCodegenExtension extension = project.getExtensions().getByType(TestcontainersJooqCodegenExtension.class);
            task.getSkip().convention(extension.getSkip());
            task.getSkipIfInputIsUnchanged().convention(extension.getSkipIfInputIsUnchanged());
            task.getDatabase().convention(extension.getDatabase());
            task.getJooq().convention(extension.getJooq());
            task.getFlyway().convention(extension.getFlyway());
            task.getLiquibase().convention(extension.getLiquibase());
        });
    }

    public static class TestcontainersJooqCodegenExtension {
        private final Property<Boolean> skip;
        private final Property<Boolean> skipIfInputIsUnchanged;
        private final Property<DatabaseProps> database;
        private final Property<JooqProps> jooq;
        private final Property<FlywayRunner> flyway;
        private final Property<LiquibaseRunner> liquibase;

        public TestcontainersJooqCodegenExtension(Project project) {
            skip = project.getObjects().property(Boolean.class).convention(false);
            skipIfInputIsUnchanged = project.getObjects().property(Boolean.class).convention(true);
            database = project.getObjects().property(DatabaseProps.class);
            jooq = project.getObjects().property(JooqProps.class);
            flyway = project.getObjects().property(FlywayRunner.class);
            liquibase = project.getObjects().property(LiquibaseRunner.class);
        }

        public Property<Boolean> getSkip() {
            return skip;
        }

        public Property<Boolean> getSkipIfInputIsUnchanged() {
            return skipIfInputIsUnchanged;
        }

        public Property<DatabaseProps> getDatabase() {
            return database;
        }

        public Property<JooqProps> getJooq() {
            return jooq;
        }

        public Property<FlywayRunner> getFlyway() {
            return flyway;
        }

        public Property<LiquibaseRunner> getLiquibase() {
            return liquibase;
        }
    }

    public static abstract class GenerateJooqTask extends org.gradle.api.DefaultTask {
        @Input
        @Optional
        public abstract Property<Boolean> getSkip();

        @Input
        @Optional
        public abstract Property<Boolean> getSkipIfInputIsUnchanged();

        @Input
        public abstract Property<DatabaseProps> getDatabase();

        @Input
        public abstract Property<JooqProps> getJooq();

        @Input
        @Optional
        public abstract Property<FlywayRunner> getFlyway();

        @Input
        @Optional
        public abstract Property<LiquibaseRunner> getLiquibase();

        @OutputDirectory
        public abstract DirectoryProperty getOutputDir();

        @TaskAction
        public void generate() throws Exception {
            if (getSkip().getOrElse(false)) {
                getLogger().info("'Skip' is true, Skipping jOOQ code generation");
                return;
            }

            DatabaseProps database = getDatabase().get();
            if (database.getType() == null) {
                throw new IllegalArgumentException("Property 'type' should be specified inside 'database' block");
            }

            final var oldCL = Thread.currentThread().getContextClassLoader();
            final var projectClassloader = getProjectClassloader();

            MigrationRunner migrationRunner = getMigrationRunner();

            RunnerProperties properties = getRunnerProperties(projectClassloader);
            Thread.currentThread().setContextClassLoader(projectClassloader);

            String currentChecksum = getCurrentChecksum(migrationRunner, properties);

            try {
                Path outputDir = getOutputDir().get().getAsFile().toPath();
                Path checksumPath = outputDir.resolve(".testcontainers-jooq-codegen.checksum");

                if (!getSkipIfInputIsUnchanged().getOrElse(true) || changed(checksumPath, currentChecksum)) {
                    try (var targetDatasource = TargetDatasource.createOrJoinExisting(getJooq().get(), database)) {
                        doExecute(targetDatasource, migrationRunner, properties);
                    }

                    Files.createDirectories(checksumPath.getParent());
                    Files.writeString(checksumPath, currentChecksum);
                }
            } catch (Exception ex) {
                throw new RuntimeException("Error running jOOQ code generation tool", ex);
            } finally {
                closeClassloader(oldCL, projectClassloader);
            }
        }

        private String getCurrentChecksum(MigrationRunner migrationRunner, RunnerProperties properties) throws Exception {
            String jooq = getJooqConfigurationChecksum();
            String changesets = getChangesetsChecksum(migrationRunner, properties);
            return jooq + changesets;
        }

        @SuppressWarnings("UnstableApiUsage")
        private String getJooqConfigurationChecksum() throws Exception {
            JooqGenerator jooqGenerator = new JooqGenerator();
            org.jooq.meta.jaxb.Configuration configuration = jooqGenerator.getConfiguration(new GradleLogAdapter(getLogger()), getJooq().get());
            String configurationXML = configuration.toString();
            return Hashing.sha256()
                    .hashString(configurationXML, Charsets.UTF_8)
                    .toString();
        }

        private static String getChangesetsChecksum(MigrationRunner migrationRunner, RunnerProperties properties) throws Exception {
            return migrationRunner.checksum(properties);
        }

        private boolean changed(Path checksumPath, String currentChecksum) throws IOException {
            if (Files.exists(checksumPath)) {
                String storedChecksum = Files.readString(checksumPath);
                if (Objects.equals(storedChecksum, currentChecksum)) {
                    getLogger().info("Migration is not required, skipping");
                    return false;
                } else {
                    getLogger().debug(String.format("Migration checksum [%s] differs from stored checksum [%s]", currentChecksum, storedChecksum));
                    return true;
                }
            } else {
                getLogger().debug(String.format("Migration checksum [%s] differs from stored checksum [none]", currentChecksum));
                return true;
            }
        }

        private void doExecute(TargetDatasource targetDatasource, MigrationRunner migrationRunner, RunnerProperties properties) throws Exception {
            migrationRunner.run(properties, targetDatasource);

            getLogger().info("Migration completed");

            JooqGenerator jooqGenerator = new JooqGenerator();
            jooqGenerator.generateSources(new GradleLogAdapter(getLogger()), targetDatasource, getJooq().get());
            
            // Add the generated sources directory to the project's source sets
            getProject().getExtensions().getByType(org.gradle.api.plugins.JavaPluginExtension.class)
                .getSourceSets().getByName("main").getJava().srcDir(getOutputDir());
        }

        private MigrationRunner getMigrationRunner() {
            final var oFlyway = Optional.<MigrationRunner>ofNullable(getFlyway().getOrNull());
            final var oLiquibase = Optional.<MigrationRunner>ofNullable(getLiquibase().getOrNull());

            if (bothPresent(oFlyway, oLiquibase)) {
                getLogger().error(
                                """
                                Incorrect configuration is provided. Plugin supports only one migration tool.
                                Please remain only flyway or liquibase.""");
                throw new IllegalArgumentException(
                        "Both configurations for migration tool are provided, pick either flyway or liquibase");
            }

            return oLiquibase
                    .or(() -> oFlyway)
                    .orElseThrow(() -> new IllegalArgumentException("Neither liquibase nor flyway provided!"));
        }

        private RunnerProperties getRunnerProperties(URLClassLoader projectClassloader) {
            return RunnerProperties.builder()
                    .log(new GradleLogAdapter(getLogger()))
                    .mavenProject(null) // Not needed in Gradle
                    .mavenClassloader(projectClassloader)
                    .build();
        }

        private void closeClassloader(ClassLoader oldCL, URLClassLoader projectClassloader) {
            Thread.currentThread().setContextClassLoader(oldCL);
            try {
                projectClassloader.close();
            } catch (Throwable e) {
                getLogger().error("Couldn't close the classloader.", e);
            }
        }

        private URLClassLoader getProjectClassloader() {
            try {
                List<URL> urls = new ArrayList<>();
                
                // Add runtime classpath
                for (File file : getProject().getConfigurations().getByName("runtimeClasspath").getFiles()) {
                    urls.add(file.toURI().toURL());
                }
                
                return new URLClassLoader(urls.toArray(new URL[0]), getClass().getClassLoader());
            } catch (Exception e) {
                throw new RuntimeException("Couldn't create a classloader.", e);
            }
        }
    }
}
