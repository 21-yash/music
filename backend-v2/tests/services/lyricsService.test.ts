import { describe, it, expect, vi, afterEach } from 'vitest';
import { parseLrc, extractArtistNames, getLyricsWithMeta } from '../../src/services/lyricsService';

describe('Lyrics Service LRC Parser', () => {
  it('correctly parses standard timestamped LRC lines', () => {
    const lrc = `
[00:04.12] First line of the song
[00:08.50] Second line of the song
[01:15.80] Chorus starts now
    `;

    const parsed = parseLrc(lrc);
    expect(parsed.length).toBe(3);

    expect(parsed[0].timeMs).toBe(4120);
    expect(parsed[0].text).toBe('First line of the song');

    expect(parsed[1].timeMs).toBe(8500);
    expect(parsed[1].text).toBe('Second line of the song');

    expect(parsed[2].timeMs).toBe(75800);
    expect(parsed[2].text).toBe('Chorus starts now');
  });

  it('handles empty lines and lines without timestamps', () => {
    const lrc = `
[ar:Artist Name]
[ti:Song Title]

[00:10.00] Actual lyrics
[00:20.00] Another line
    `;

    const parsed = parseLrc(lrc);
    expect(parsed.length).toBe(2);
    expect(parsed[0].text).toBe('Actual lyrics');
    expect(parsed[1].text).toBe('Another line');
  });

  it('extracts all individual artist names correctly', () => {
    const artists = extractArtistNames('Irshad Kamil, Shashwat Sachdev & Arijit Singh feat. Armaan Khan');
    expect(artists).toEqual(['Irshad Kamil', 'Shashwat Sachdev', 'Arijit Singh', 'Armaan Khan']);
  });
});

describe('Lyrics Candidate Ranking — Bilingual / Translated Deprioritization', () => {
  afterEach(() => {
    vi.restoreAllMocks();
  });

  it('prefers a clean single-language synced LRC over a bilingual LRC with 2x lines at duplicate timestamps', async () => {
    const bilingualLrc = [
      '[00:32.02] Manwa laage, o manwa laage',
      '[00:32.02] My heart feels attached, oh my heart feels attached',
      '[00:36.99] Laage re sanware',
      '[00:36.99] Attached to you, my beloved',
      '[00:39.88] Laage re sanware',
      '[00:39.88] Attached to you, my beloved',
      '[00:42.33] Le tera hua jiya ka',
      '[00:42.33] This village of my heart became yours',
      '[00:47.00] Manwa laage',
      '[00:47.00] My heart feels attached',
    ].join('\n');

    const cleanLrc = [
      '[00:32.38] Manwa laage',
      '[00:35.25] O manwa laage',
      '[00:37.17] Laage re sanware',
      '[00:40.11] Laage re sanware',
      '[00:42.42] Le tera hua jiya ka ye gaanv re',
      '[00:47.21] Manwa laage',
    ].join('\n');

    const bilingualCand = {
      id: 36043641,
      trackName: 'Manwa Laage',
      artistName: 'Arijit Singh',
      duration: 272,
      instrumental: false,
      syncedLyrics: bilingualLrc,
      plainLyrics: '',
    };

    const cleanCand = {
      id: 30047096,
      trackName: 'Manwa Laage',
      artistName: 'Arijit Singh',
      duration: 272,
      instrumental: false,
      syncedLyrics: cleanLrc,
      plainLyrics: '',
    };

    vi.spyOn(globalThis, 'fetch').mockImplementation(async (input) => {
      const url = String(input);
      if (url.includes('/api/get')) {
        return new Response(JSON.stringify(bilingualCand), { status: 200 });
      }
      return new Response(JSON.stringify([bilingualCand, cleanCand]), { status: 200 });
    });

    const outcome = await getLyricsWithMeta('Manwa Laage', 'Arijit Singh', 272);
    expect(outcome.result.isSynced).toBe(true);
    expect(outcome.result.lines).toHaveLength(6);
    expect(outcome.result.lines.map((l) => l.text)).not.toContain(
      'My heart feels attached, oh my heart feels attached',
    );
  });
});
