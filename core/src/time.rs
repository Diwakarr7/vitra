//! Rational time: frame-accurate, never floating-point seconds.

use std::cmp::Ordering;
use std::ops::{Add, Sub};

fn gcd(mut a: i64, mut b: i64) -> i64 {
    a = a.abs();
    b = b.abs();
    while b != 0 {
        let t = b;
        b = a % b;
        a = t;
    }
    if a == 0 { 1 } else { a }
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
        assert!(den != 0, "denominator must be non-zero");
        let g = gcd(num, den);
        let (mut n, mut d) = (num / g, den / g);
        if d < 0 {
            n = -n;
            d = -d;
        }
        Self { num: n, den: d }
    }

    /// Time of frame `frame` at `fps_num/fps_den` frames per second.
    pub fn from_frame(frame: i64, fps_num: i64, fps_den: i64) -> Self {
        Self::new(frame * fps_den, fps_num)
    }

    pub fn to_frame(self, fps_num: i64, fps_den: i64) -> i64 {
        // round to nearest frame
        let n = self.num * fps_num;
        let d = self.den * fps_den;
        (2 * n + d) / (2 * d)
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
        Self::new(self.num * rhs.den + rhs.num * self.den, self.den * rhs.den)
    }
}

impl Sub for RationalTime {
    type Output = Self;
    fn sub(self, rhs: Self) -> Self {
        Self::new(self.num * rhs.den - rhs.num * self.den, self.den * rhs.den)
    }
}

impl Ord for RationalTime {
    fn cmp(&self, other: &Self) -> Ordering {
        (self.num * other.den).cmp(&(other.num * self.den))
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
