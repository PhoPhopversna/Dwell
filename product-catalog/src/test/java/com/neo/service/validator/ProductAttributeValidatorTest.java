package com.neo.service.validator;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.neo.entity.AttributeDefinition;
import com.neo.entity.AttributeDefinition.DataType;
import com.neo.entity.Category;
import com.neo.exception.AttributeValidationException;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class ProductAttributeValidatorTest {

  private final ProductAttributeValidator validator = new ProductAttributeValidator();
  private Category laptops;

  @BeforeEach
  void setUp() {
    laptops = new Category("Laptops", null);
    AttributeDefinition storage =
        new AttributeDefinition(laptops, "storage_gb", "Storage (GB)", DataType.NUMBER);
    storage.setRequired(true);
    AttributeDefinition color = new AttributeDefinition(laptops, "color", "Color", DataType.SELECT);
    color.setOptions(List.of("silver", "black"));
    color.setRequired(true);
    laptops.getAttributeDefinitions().addAll(List.of(storage, color));
  }

  private static List<String> errors(Runnable call) {
    try {
      call.run();
      return List.of();
    } catch (AttributeValidationException e) {
      return e.getErrors();
    }
  }

  @Test
  void aProductMustHaveEveryRequiredAttribute() {
    assertThatThrownBy(() -> validator.validate(laptops, Map.of("storage_gb", 256)))
        .isInstanceOf(AttributeValidationException.class);
    org.assertj.core.api.Assertions.assertThat(
            errors(() -> validator.validate(laptops, Map.of("storage_gb", 256))))
        .containsExactly("Missing required attribute: color");
  }

  @Test
  void aVariantOnlyNeedsWhatDiffersFromTheProduct() {
    assertThatCode(() -> validator.validateVariant(laptops, Map.of("storage_gb", 512)))
        .doesNotThrowAnyException();
    assertThatCode(() -> validator.validateVariant(laptops, Map.of())).doesNotThrowAnyException();
    assertThatCode(() -> validator.validateVariant(laptops, null)).doesNotThrowAnyException();
  }

  @Test
  void aVariantCantUseKeysTheCategoryDoesntDefine() {
    // The label instead of the key, and a made-up key: both unknown
    org.assertj.core.api.Assertions.assertThat(
            errors(
                () -> validator.validateVariant(laptops, Map.of("Storage (GB)", 512, "DDD", "M"))))
        .containsExactlyInAnyOrder(
            "Unknown attribute for this category: Storage (GB)",
            "Unknown attribute for this category: DDD");
  }

  @Test
  void aVariantsValuesMustHaveTheDefinedType() {
    org.assertj.core.api.Assertions.assertThat(
            errors(
                () ->
                    validator.validateVariant(
                        laptops, Map.of("storage_gb", "512", "color", "red"))))
        .containsExactlyInAnyOrder(
            "storage_gb must be a number", "color must be one of [silver, black]");
  }
}
