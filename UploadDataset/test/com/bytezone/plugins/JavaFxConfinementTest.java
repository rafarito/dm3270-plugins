package com.bytezone.plugins;

import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.lang.ArchRule;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

@DisplayName ("JavaFX confinado ao dialogo e aos avisos")
class JavaFxConfinementTest
{
  private static final JavaClasses PLUGIN =
      new ClassFileImporter ().withImportOption (ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
                              .importPackages ("com.bytezone.plugins");

  // ---------------------------------------------------------------------------------//
  @Test
  @DisplayName ("so UploadStage e FxAlerts dependem do JavaFX")
  void oJavaFxNaoVazaParaOCodigoPuro ()
  // ---------------------------------------------------------------------------------//
  {
    ArchRule regra = noClasses ()
        .that ().haveNameNotMatching ("com\\.bytezone\\.plugins\\.(UploadStage|FxAlerts)(\\$.*)?")
        .should ().dependOnClassesThat ().resideInAPackage ("javafx..")
        .because ("a logica do upload tem de rodar e ser testada sem toolkit grafico");

    regra.check (PLUGIN);
  }
}
