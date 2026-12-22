#pragma once

// XYOFFSET uses 12.4 fixed-point coordinates. In interlaced frame mode,
// fields can alternate between integer and half-line drawing origins.
// Only compensate the half-line paired with the previous field's integer.
inline float FieldOffsetY(unsigned y, unsigned previous, bool interlacedFrame)
{
	if(interlacedFrame && (y & 15) == 8 && y == previous + 8) y = previous;
	return static_cast<float>(y) / 16.0f;
}
