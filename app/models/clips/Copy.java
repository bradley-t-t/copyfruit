package models.clips;

/// A clip with its place in the order of copies here, and the time in milliseconds it got here.
public record Copy(Clip clip, long number, long at) {
}
