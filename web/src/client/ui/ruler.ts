/** Measuring on the grid the way the rules count it: every square, diagonal or not, is 5 feet. */
export function feetBetween(a: [number, number], b: [number, number]): number {
  return Math.max(Math.abs(a[0] - b[0]), Math.abs(a[1] - b[1])) * 5;
}
