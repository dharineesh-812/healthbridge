package com.healthbridge.discovery;

import jakarta.validation.*;
import jakarta.validation.constraints.Pattern;
import java.lang.annotation.*;

@Target({
  ElementType.FIELD,
  ElementType.PARAMETER,
  ElementType.RECORD_COMPONENT,
  ElementType.METHOD
})
@Retention(RetentionPolicy.RUNTIME)
@Constraint(validatedBy = {})
@Pattern(regexp = "IN_PERSON|VIDEO|BOTH")
public @interface PatternMode {
  String message() default "Unknown consultation mode";

  Class<?>[] groups() default {};

  Class<? extends Payload>[] payload() default {};
}
