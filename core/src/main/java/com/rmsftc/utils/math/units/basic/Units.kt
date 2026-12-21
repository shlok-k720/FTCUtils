package com.rmsftc.utils.math.units.basic

import com.rmsftc.utils.math.units.NumericalUnit

/**
 * Factors are "from base unit": how many of the unit make one base unit.
 * Base units: radian, meter, second.
 */
enum class AngleUnit(val factor: Double) : NumericalUnit<AngleUnit> {
    DEGREE(180.0 / Math.PI),
    RADIAN(1.0),
    REVOLUTION(1.0 / (2.0 * Math.PI));
    override fun baseFactor(): com.rmsftc.utils.math.units.NumericalValue<AngleUnit> {
        return com.rmsftc.utils.math.units.NumericalValue.of(factor, this)
    }
}

enum class DistanceUnit(val factor: Double) : NumericalUnit<DistanceUnit> {
    METER(1.0),
    CENTIMETER(100.0),
    MILLIMETER(1_000.0),
    INCH(39.3701),
    FOOT(3.28084);
    override fun baseFactor(): com.rmsftc.utils.math.units.NumericalValue<DistanceUnit> {
        return com.rmsftc.utils.math.units.NumericalValue.of(factor, this)
    }
}

enum class TimeUnit(val factor: Double) : NumericalUnit<TimeUnit> {
    MINUTE(1 / 60.0),
    SECOND(1.0),
    MILLISECOND(1_000.0),
    MICROSECOND(1_000_000.0),
    NANOSECOND(1_000_000_000.0);
    override fun baseFactor(): com.rmsftc.utils.math.units.NumericalValue<TimeUnit> {
        return com.rmsftc.utils.math.units.NumericalValue.of(factor, this)
    }
}

enum class NumberUnit : NumericalUnit<NumberUnit> {
    INST;
    override fun baseFactor(): com.rmsftc.utils.math.units.NumericalValue<NumberUnit> {
        return com.rmsftc.utils.math.units.NumericalValue.of(1.0, this)
    }
}

/** Unit division: `AngleUnit.DEGREE / TimeUnit.SECOND` is deg/s. */
operator fun NumericalUnit<*>.div(other: NumericalUnit<*>):
        com.rmsftc.utils.math.units.CompoundUnit = divide(other)

/** Unit multiplication: velocity unit * time unit is an angle unit. */
operator fun NumericalUnit<*>.times(other: NumericalUnit<*>):
        com.rmsftc.utils.math.units.CompoundUnit = multiply(other)
