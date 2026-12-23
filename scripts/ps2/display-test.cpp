#include "FieldOffset.h"
#include <cassert>

int main()
{
	const unsigned origin = 1936 * 16;
	unsigned previous = 0;
	for(int i = 0; i < 60; ++i)
	{
		const unsigned y = origin + (i % 2) * 8;
		assert(FieldOffsetY(y, previous, true) == 1936.f);
		previous = y;
	}
	assert(FieldOffsetY(origin + 8, origin, false) == 1936.5f);
	assert(FieldOffsetY(origin + 8, origin + 8, true) == 1936.5f);
	assert(FieldOffsetY(origin + 4, origin, true) == 1936.25f);
	assert(FieldOffsetY(origin + 24, origin, true) == 1937.5f);
}
