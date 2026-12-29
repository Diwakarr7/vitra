//! Rational time: frame-accurate, never floating-point seconds.

use std::cmp::Ordering;
use std::ops::{Add, Sub};

fn gcd(mut a: i128, mut b: i128) -> i128 {
    a = a.abs();
    b = b.abs();
    while b != 0 {
        let t = b;
        b = a % b;
        a = t;
    }
    if a == 0 { 1 } else { a }
}

fn normalize(num: i128, den: i128) -> RationalTime {
    assert!(den != 0, "denominator must be non-zero");
    let g = gcd(num, den);
    let (mut n, mut d) = (num / g, den / g);
    if d < 0 {
        n = -n;
        d = -d;
    }
    RationalTime {
        num: i64::try_from(n).expect("RationalTime overflow: numerator out of i64 range"),
        den: i64::try_from(d).expect("RationalTime overflow: denominator out of i64 range"),
    }
}

/// A point/duration in time as `num/den` seconds, always normalized, den > 0.
#[derive(Clone, Copy, Debug, PartialEq, Eq, Hash)]
pub struct RationalTime {
    pub num: i64,
    pub den: i64,
}

impl RationalTime {
    pub const ZERO: Self = Self { num: 0, den: 1 };

    pub fn new(num: i64, den: i64) -> Self {
        normalize(num as i128, den as i128)
    }

    /// Time of frame `frame` at `fps_num/fps_den` frames per second.
    pub fn from_frame(frame: i64, fps_num: i64, fps_den: i64) -> Self {
        normalize(frame as i128 * fps_den as i128, fps_num as i128)
    }

    pub fn to_frame(self, fps_num: i64, fps_den: i64) -> i64 {
        // round to nearest frame
        let n = self.num as i128 * fps_num as i128;
        let d = self.den as i128 * fps_den as i128;
        // round half away from zero (correct for negative times too)
        let q = if n >= 0 { (2 * n + d) / (2 * d) } else { -((2 * (-n) + d) / (2 * d)) };
        i64::try_from(q).expect("frame number out of i64 range")
    }

    pub fn as_seconds_f64(self) -> f64 {
        self.num as f64 / self.den as f64
    }

    pub fn is_negative(self) -> bool {
        self.num < 0
    }
}

impl Add for RationalTime {
    type Output = Self;
    fn add(self, rhs: Self) -> Self {
        normalize(self.num as i128 * rhs.den as i128 + rhs.num as i128 * self.den as i128, self.den as i128 * rhs.den as i128)
    }
}

impl Sub for RationalTime {
    type Output = Self;
    fn sub(self, rhs: Self) -> Self {
        normalize(self.num as i128 * rhs.den as i128 - rhs.num as i128 * self.den as i128, self.den as i128 * rhs.den as i128)
    }
}

impl Ord for RationalTime {
    fn cmp(&self, other: &Self) -> Ordering {
        (self.num as i128 * other.den as i128).cmp(&(other.num as i128 * self.den as i128))
    }
}
impl PartialOrd for RationalTime {
    fn partial_cmp(&self, other: &Self) -> Option<Ordering> {
        Some(self.cmp(other))
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn normalizes() {
        assert_eq!(RationalTime::new(2, 4), RationalTime::new(1, 2));
        assert_eq!(RationalTime::new(1, -2).den, 2);
        assert_eq!(RationalTime::new(1, -2).num, -1);
    }

    #[test]
    fn frame_roundtrip_23976() {
        let t = RationalTime::from_frame(240, 24000, 1001);
        assert_eq!(t.to_frame(24000, 1001), 240);
    }

    #[test]
    fn add_sub_cmp() {
        let a = RationalTime::new(1, 30);
        let b = RationalTime::new(1, 30);
        assert_eq!(a + b, RationalTime::new(1, 15));
        assert_eq!(a - b, RationalTime::ZERO);
        assert!(RationalTime::new(1, 24) > RationalTime::new(1, 30));
    }
}
