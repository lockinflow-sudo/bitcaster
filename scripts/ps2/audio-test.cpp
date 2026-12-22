#include "SH_LibreAudio.h"
#include "ext/libretro.h"
#include <cassert>

static std::vector<int16> output;
retro_audio_sample_batch_t g_set_audio_sample_batch_cb = [](const int16_t* data, size_t frames) {
	output.insert(output.end(), data, data + frames * 2);
	return frames;
};

int main()
{
	CSH_LibreAudio audio;
	// Exercise both the old 22-update batch and the new four-update batch.
	for(int updates : {22, 4})
	for(int hz : {50, 60})
	{
		std::vector<int16> block(updates * 45 * 2);
		output.clear();
		int sample = 0;
		for(int frame = 1; frame <= hz; ++frame)
		{
			while(sample + int(block.size()) <= frame * 88200 / hz)
			{
				for(auto& value : block) value = sample++ % 32768;
				audio.Write(block.data(), block.size(), 44100);
			}
			// Simulate missing a presentation deadline.
			if(frame < 10 || frame > 11) audio.ProcessBuffer();
		}
		audio.ProcessBuffer();
		assert(output.size() == size_t(sample));
		for(int i = 0; i < sample; ++i) assert(output[i] == i % 32768);
		audio.Write(block.data(), block.size(), 44100);
		audio.Reset();
		audio.ProcessBuffer();
		assert(output.size() == size_t(sample));
	}
}
