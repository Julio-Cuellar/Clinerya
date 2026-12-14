package com.jclinical.records.domain.model;

import java.util.regex.Pattern;

public record VitalSigns(
    Double temperature,
    String bloodPressure,
    Integer heartRate,
    Integer respiratoryRate,
    Double weight,
    Double height,
    Double bmi,
    Integer oxygenSaturation
) {
    static final double MIN_TEMPERATURE = 30.0;
    static final double MAX_TEMPERATURE = 45.0;
    static final int MIN_HEART_RATE = 20;
    static final int MAX_HEART_RATE = 300;
    static final int MIN_RESPIRATORY_RATE = 5;
    static final int MAX_RESPIRATORY_RATE = 80;
    static final int MIN_OXYGEN_SATURATION = 0;
    static final int MAX_OXYGEN_SATURATION = 100;
    static final double MAX_WEIGHT_KG = 700.0;

    /** Formato que captura el formulario ("120/80"), con "mmHg" opcional. */
    private static final Pattern BLOOD_PRESSURE =
            Pattern.compile("^\\d{2,3}\\s*/\\s*\\d{2,3}(\\s*mmHg)?$", Pattern.CASE_INSENSITIVE);

    /**
     * Crea los signos vitales validando los rangos clínicos. Todos los valores son opcionales;
     * los que vienen informados deben estar dentro de rango. La talla se captura en metros
     * (el IMC se calcula como peso / talla²).
     *
     * @throws IllegalArgumentException si algún valor informado está fuera de rango
     */
    public static VitalSigns create(Double temperature, String bloodPressure, Integer heartRate,
                                   Integer respiratoryRate, Double weight, Double height, Integer oxygenSaturation) {
        validate(temperature, bloodPressure, heartRate, respiratoryRate, weight, height, oxygenSaturation);
        Double bmi = null;
        if (weight != null && height != null && height > 0) {
            double rawBmi = weight / (height * height);
            bmi = Math.round(rawBmi * 100.0) / 100.0;
        }
        return new VitalSigns(temperature, bloodPressure, heartRate, respiratoryRate, weight, height, bmi, oxygenSaturation);
    }

    private static void validate(Double temperature, String bloodPressure, Integer heartRate,
                                 Integer respiratoryRate, Double weight, Double height, Integer oxygenSaturation) {
        if (temperature != null
                && !(temperature >= MIN_TEMPERATURE && temperature <= MAX_TEMPERATURE)) {
            throw new IllegalArgumentException("La temperatura debe estar entre 30 y 45 °C.");
        }
        if (bloodPressure != null && !bloodPressure.isBlank()
                && !BLOOD_PRESSURE.matcher(bloodPressure.trim()).matches()) {
            throw new IllegalArgumentException("La presión arterial debe tener el formato sistólica/diastólica, por ejemplo 120/80.");
        }
        if (heartRate != null && (heartRate < MIN_HEART_RATE || heartRate > MAX_HEART_RATE)) {
            throw new IllegalArgumentException("La frecuencia cardiaca debe estar entre 20 y 300 latidos por minuto.");
        }
        if (respiratoryRate != null
                && (respiratoryRate < MIN_RESPIRATORY_RATE || respiratoryRate > MAX_RESPIRATORY_RATE)) {
            throw new IllegalArgumentException("La frecuencia respiratoria debe estar entre 5 y 80 respiraciones por minuto.");
        }
        if (weight != null && !(weight > 0 && weight <= MAX_WEIGHT_KG)) {
            throw new IllegalArgumentException("El peso debe ser mayor que 0 y no superar 700 kg.");
        }
        if (height != null && !(height > 0 && Double.isFinite(height))) {
            throw new IllegalArgumentException("La talla debe ser mayor que 0 (se captura en metros).");
        }
        if (oxygenSaturation != null
                && (oxygenSaturation < MIN_OXYGEN_SATURATION || oxygenSaturation > MAX_OXYGEN_SATURATION)) {
            throw new IllegalArgumentException("La saturación de oxígeno debe estar entre 0 y 100 %.");
        }
    }
}
