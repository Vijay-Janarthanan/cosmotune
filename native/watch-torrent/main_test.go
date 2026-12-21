package main

import (
	"bytes"
	"context"
	"fmt"
	"io"
	"log/slog"
	"net/http"
	"os"
	"path/filepath"
	"testing"
	"time"

	"github.com/anacrolix/torrent"
	"github.com/anacrolix/torrent/bencode"
	"github.com/anacrolix/torrent/metainfo"
)

func startTestStream(t *testing.T, ctx context.Context, file *torrent.File, cache *pieceCache) (string, func()) {
	t.Helper()
	ctx, cancel := context.WithCancel(ctx)
	urls := make(chan string, 1)
	finished := make(chan error, 1)
	go func() { finished <- serve(ctx, file, cache, func(result reply) { urls <- result.URL }) }()
	var address string
	select {
	case address = <-urls:
	case err := <-finished:
		cancel()
		t.Fatal(err)
	case <-ctx.Done():
		cancel()
		t.Fatal(ctx.Err())
	}
	return address, func() {
		cancel()
		select {
		case <-finished:
		case <-time.After(time.Second):
			t.Fatal("server did not stop after playback ended")
		}
	}
}

// A player drops the old range request on seek, often while still waiting for its first piece.
func TestSeekCancelsStalledRead(t *testing.T) {
	config := localConfig()
	cache := &pieceCache{capacity: cacheBytes}
	config.DefaultStorage = cache
	config.Slogger = slog.New(slog.DiscardHandler)
	client, err := torrent.NewClient(config)
	if err != nil {
		t.Fatal(err)
	}
	defer client.Close()
	data, err := bencode.Marshal(metainfo.Info{
		Name: "no-peers.mp4", Length: 32 << 10, PieceLength: 16 << 10, Pieces: make([]byte, 40),
	})
	if err != nil {
		t.Fatal(err)
	}
	item, err := client.AddTorrent(&metainfo.MetaInfo{InfoBytes: data})
	if err != nil {
		t.Fatal(err)
	}
	address, stop := startTestStream(t, t.Context(), item.Files()[0], cache)
	defer stop()
	changes := item.SubscribePieceStateChanges()
	defer changes.Close()
	ctx, cancel := context.WithTimeout(t.Context(), 2*time.Second)
	defer cancel()
	request, err := http.NewRequestWithContext(ctx, http.MethodGet, address, nil)
	if err != nil {
		t.Fatal(err)
	}
	request.Header.Set("Range", "bytes=16384-")
	response, err := http.DefaultClient.Do(request)
	if err != nil {
		t.Fatalf("range headers blocked on missing peers: %v", err)
	}
	defer response.Body.Close()
	if response.StatusCode != http.StatusPartialContent || response.Header.Get("Content-Range") != "bytes 16384-32767/32768" {
		t.Fatalf("bad range response: %v", response.Header)
	}
	waitPriority := func(want torrent.PiecePriority) {
		t.Helper()
		deadline := time.After(time.Second)
		for item.PieceState(1).Priority != want {
			select {
			case <-changes.Values:
			case <-deadline:
				t.Fatalf("piece priority did not become %v", want)
			}
		}
	}
	waitPriority(torrent.PiecePriorityNow)
	cancel()
	waitPriority(torrent.PiecePriorityNone)
}

func TestStreamReadaheadFollowsSequentialReadsAndResetsOnSeek(t *testing.T) {
	ahead := streamReadahead(cacheBytes, 8<<20)
	for _, step := range []struct {
		start, pos int64
		want       int64
	}{
		{0, 0, 1},
		{0, 2, 1},
		{0, 32 << 10, (8 << 20) + 1},
		{0, 16 << 20, 16 << 20},
		{0, 64 << 20, 32 << 20},
		{1 << 30, (1 << 30) + 1024, 1},
	} {
		ctx := torrent.ReadaheadContext{ContiguousReadStartPos: step.start, CurrentPos: step.pos}
		if got := ahead(ctx); got != step.want {
			t.Fatalf("readahead at %+v = %d, want %d", ctx, got, step.want)
		}
	}
	small := streamReadahead(32<<20, 1<<20)
	if got := small(torrent.ReadaheadContext{CurrentPos: 128 << 20}); got > (32<<20)/3 {
		t.Fatalf("small cache prefetch is too large: %d", got)
	}
}

func TestStreamsAndSeeksFromLocalBitTorrentPeer(t *testing.T) {
	dir := t.TempDir()
	name := filepath.Join(dir, "cosmotune-fixture.mp4")
	payload := bytes.Repeat([]byte("Cosmotune local test media"), 4096)
	if err := os.WriteFile(name, payload, 0600); err != nil {
		t.Fatal(err)
	}
	info := metainfo.Info{PieceLength: 16 << 10}
	if err := info.BuildFromFilePath(name); err != nil {
		t.Fatal(err)
	}
	data, err := bencode.Marshal(info)
	if err != nil {
		t.Fatal(err)
	}
	meta := &metainfo.MetaInfo{InfoBytes: data}
	ctx, cancel := context.WithTimeout(context.Background(), 12*time.Second)
	defer cancel()
	seedConfig := localConfig()
	seedConfig.DataDir, seedConfig.Seed = dir, true
	seed, err := torrent.NewClient(seedConfig)
	if err != nil {
		t.Fatal(err)
	}
	defer seed.Close()
	source, err := seed.AddTorrent(meta)
	if err != nil {
		t.Fatal(err)
	}
	if err := source.VerifyDataContext(ctx); err != nil {
		t.Fatal(err)
	}
	playerConfig := localConfig()
	// Force an eviction before seeking back into the second piece.
	cache := &pieceCache{capacity: 3 * info.PieceLength}
	playerConfig.DefaultStorage = cache
	player, err := torrent.NewClient(playerConfig)
	if err != nil {
		t.Fatal(err)
	}
	defer player.Close()
	item, _ := player.AddTorrentInfoHash(meta.HashInfoBytes())
	item.AddPeers([]torrent.PeerInfo{{Addr: seed.ListenAddrs()[0]}})
	file, err := resolveFile(ctx, item, offer{})
	if err != nil {
		t.Fatal(err)
	}
	address, stop := startTestStream(t, ctx, file, cache)
	defer stop()
	for _, check := range []struct {
		rangeHeader string
		start, end  int
	}{
		{"bytes=20000-20063", 20000, 20064},
		{"bytes=40000-40063", 40000, 40064},
		{"bytes=8-39", 8, 40},
		{"bytes=-64", len(payload) - 64, len(payload)},
		{"bytes=20000-20063", 20000, 20064},
		{"bytes=98500-", 98500, len(payload)},
	} {
		request, err := http.NewRequestWithContext(ctx, http.MethodGet, address, nil)
		if err != nil {
			t.Fatal(err)
		}
		request.Header.Set("Range", check.rangeHeader)
		response, err := http.DefaultClient.Do(request)
		if err != nil {
			t.Fatal(err)
		}
		content, err := io.ReadAll(response.Body)
		response.Body.Close()
		if err != nil || response.StatusCode != http.StatusPartialContent || !bytes.Equal(content, payload[check.start:check.end]) {
			t.Fatalf("bad response for %s: status %d, %d bytes, %v", check.rangeHeader, response.StatusCode, len(content), err)
		}
		want := fmt.Sprintf("bytes %d-%d/%d", check.start, check.end-1, len(payload))
		if response.Header.Get("Accept-Ranges") != "bytes" || response.Header.Get("Content-Range") != want {
			t.Fatalf("bad seek headers for %s: %v", check.rangeHeader, response.Header)
		}
		if check.rangeHeader == "bytes=-64" && item.PieceState(1).Complete {
			t.Fatal("evicted piece still marked complete before backward seek")
		}
	}
}

func TestStreamCacheSizeFollowsTheRequestWithinLimits(t *testing.T) {
	for _, check := range []struct {
		megabytes int
		want      int64
	}{{0, cacheBytes}, {-5, cacheBytes}, {31, cacheBytes}, {32, 32 << 20}, {192, 192 << 20}, {512, 512 << 20}, {513, cacheBytes}} {
		if got := cacheCapacity(check.megabytes); got != check.want {
			t.Fatalf("cacheCapacity(%d) = %d, want %d", check.megabytes, got, check.want)
		}
	}
}
