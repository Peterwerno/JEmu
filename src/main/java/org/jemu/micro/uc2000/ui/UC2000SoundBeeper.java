/*
 * Copyright (C) 2026 Peter Werno
 *
 * This library is free software; you can redistribute it and/or
 * modify it under the terms of the GNU Lesser General Public
 * License as published by the Free Software Foundation; either
 * version 2.1 of the License, or (at your option) any later version.
 *
 * This library is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the GNU
 * Lesser General Public License for more details.
 *
 * You should have received a copy of the GNU Lesser General Public
 * License along with this library; if not, write to the Free Software
 * Foundation, Inc., 51 Franklin Street, Fifth Floor, Boston,
 * MA 02110-1301  USA
 */
package org.jemu.micro.uc2000.ui;

import java.util.logging.Level;
import java.util.logging.Logger;
import javax.sound.sampled.AudioFormat;
import javax.sound.sampled.AudioSystem;
import javax.sound.sampled.LineUnavailableException;
import javax.sound.sampled.SourceDataLine;

import org.jemu.micro.uc2000.UC2000Beeper;

/**
 * Plays the UC-2000 sounds on the host's audio output:
 * <ul>
 * <li>beep: 4096 Hz for 1024/32768 s (about 31 ms)</li>
 * <li>tremolo (alarm): alternating 6554 Hz and 4096 Hz every 62.5 ms</li>
 * </ul>
 * Frequencies and timing measured from the samples of Emulator2000.
 * Sounds are played in real time when requested (the emulated time stamps
 * are ignored). If no audio output is available the beeper stays silent.
 *
 * @author Peter Werno
 */
public class UC2000SoundBeeper implements UC2000Beeper {

    private static final int SAMPLE_RATE = 44100;
    private static final int CHUNK = SAMPLE_RATE / 200;            // 5 ms
    private static final int BEEP_SAMPLES = SAMPLE_RATE * 1024 / 32768;
    private static final int TREMOLO_HALF_PERIOD = SAMPLE_RATE / 16; // 62.5 ms
    private static final double LOW = 32768 / 8.0;                  // 4096 Hz
    private static final double HIGH = 32768 / 5.0;                 // 6553.6 Hz
    private static final double AMPLITUDE = 0.25 * Short.MAX_VALUE;

    private final Object lock = new Object();
    private int beepRemaining = 0;
    private boolean tremolo = false;
    private long tremoloPos = 0;
    private double phase = 0;
    private volatile boolean running = true;

    public UC2000SoundBeeper() {
        Thread thread = new Thread(this::play, "UC2000 sound");
        thread.setDaemon(true);
        thread.start();
    }

    @Override
    public void beep(double time) {
        synchronized (this.lock) {
            this.beepRemaining = BEEP_SAMPLES;
        }
    }

    @Override
    public void startTremolo(double time) {
        synchronized (this.lock) {
            if (!this.tremolo) {
                this.tremolo = true;
                this.tremoloPos = 0;
            }
        }
    }

    @Override
    public void stopTremolo(double time) {
        synchronized (this.lock) {
            this.tremolo = false;
        }
    }

    /** Ends the sound thread and releases the audio line. */
    public void close() {
        this.running = false;
    }

    private void play() {
        AudioFormat format = new AudioFormat(SAMPLE_RATE, 16, 1, true, false);
        try (SourceDataLine line = AudioSystem.getSourceDataLine(format)) {
            line.open(format, CHUNK * 2 * 4);
            line.start();
            byte[] buffer = new byte[CHUNK * 2];
            while (this.running) {
                fill(buffer);
                line.write(buffer, 0, buffer.length);
            }
        }
        catch (LineUnavailableException | IllegalArgumentException | SecurityException ex) {
            Logger.getLogger(UC2000SoundBeeper.class.getName()).log(Level.INFO, "No audio output - sound disabled ({0})", ex.getMessage());
        }
    }

    private void fill(byte[] buffer) {
        synchronized (this.lock) {
            for (int i = 0; i < CHUNK; i++) {
                double frequency = 0;
                if (this.tremolo) {
                    frequency = (this.tremoloPos++ / TREMOLO_HALF_PERIOD) % 2 == 0 ? HIGH : LOW;
                }
                else if (this.beepRemaining > 0) {
                    this.beepRemaining--;
                    frequency = LOW;
                }
                short sample = 0;
                if (frequency > 0) {
                    this.phase += frequency / SAMPLE_RATE;
                    this.phase -= Math.floor(this.phase);
                    sample = (short)(this.phase < 0.5 ? AMPLITUDE : -AMPLITUDE);   // piezo: square wave
                }
                buffer[2 * i] = (byte)sample;
                buffer[2 * i + 1] = (byte)(sample >> 8);
            }
        }
    }
}
