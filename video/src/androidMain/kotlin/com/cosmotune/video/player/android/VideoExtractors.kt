package com.cosmotune.video.player.android

import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.extractor.DefaultExtractorsFactory
import androidx.media3.extractor.Extractor
import androidx.media3.extractor.ExtractorOutput
import androidx.media3.extractor.ExtractorsFactory
import androidx.media3.extractor.ForwardingExtractor
import androidx.media3.extractor.ForwardingExtractorOutput
import androidx.media3.extractor.IndexSeekMap
import androidx.media3.extractor.SeekMap
import androidx.media3.extractor.mkv.MatroskaExtractor
import androidx.media3.extractor.mp4.FragmentedMp4Extractor
import com.cosmotune.video.player.MatroskaClusters
import com.cosmotune.video.player.FragmentSeekIndex
import java.io.File

/** Extra tail reads are safe for downloads and movies that honoured a byte range. */
@OptIn(UnstableApi::class)
internal class VideoExtractors(
    private val network: DefaultExtractorsFactory = DefaultExtractorsFactory(),
) : ExtractorsFactory by network {
    private val rangedMovies = DefaultExtractorsFactory()
        .setFragmentedMp4ExtractorFlags(FragmentedMp4Extractor.FLAG_READ_MFRA_FOR_SEEK_MAP)
        .setTsExtractorTimestampSearchBytes(188 * 5_000)
    private val downloads = DefaultExtractorsFactory()
        .setFragmentedMp4ExtractorFlags(
            FragmentedMp4Extractor.FLAG_READ_MFRA_FOR_SEEK_MAP or FragmentedMp4Extractor.FLAG_MERGE_FRAGMENTED_SIDX,
        )
        // Allow for sparse clock references in high-bitrate transport streams.
        .setTsExtractorTimestampSearchBytes(188 * 5_000)

    override fun createExtractors(uri: Uri, responseHeaders: Map<String, List<String>>): Array<Extractor> {
        // A fragmented MP4 may carry its only seek index at the end. Do not probe a server that ignored Range.
        val requests = VideoRequestHeaders.current
        val ranged = requests.rangedMovieUrl
        if (ranged != null && (uri.toString() == ranged || uri.toString() == requests.movieUrl)) {
            return rangedMovies.createExtractors(uri, responseHeaders)
        }
        if (uri.scheme != "file" && uri.scheme != "content") return network.createExtractors(uri, responseHeaders)
        val result = downloads.createExtractors(uri, responseHeaders)
        val path = uri.path?.takeIf { uri.scheme == "file" } ?: return result
        return result.apply {
            for (i in indices) {
                val extractor = this[i]
                val reader = when (extractor.underlyingImplementation) {
                    is MatroskaExtractor -> MatroskaClusters::read
                    is FragmentedMp4Extractor -> FragmentSeekIndex::read
                    else -> continue
                }
                this[i] = object : ForwardingExtractor(extractor) {
                    val index by lazy(LazyThreadSafetyMode.NONE) { reader(File(path)) }
                    override fun init(output: ExtractorOutput) {
                        super.init(object : ForwardingExtractorOutput(output) {
                            override fun seekMap(seekMap: SeekMap) {
                                // The loader thread reaches this only after the container was identified.
                                val fallback = if (seekMap.isSeekable) null else index
                                if (fallback == null) super.seekMap(seekMap)
                                else super.seekMap(IndexSeekMap(fallback.positions, fallback.timesUs, fallback.duration(seekMap.durationUs)))
                            }
                        })
                    }
                }
            }
        }
    }
}
