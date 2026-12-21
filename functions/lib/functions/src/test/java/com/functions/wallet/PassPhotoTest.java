package com.functions.wallet;

import static org.junit.Assert.*;
import static org.mockito.Mockito.*;

import com.functions.firebase.services.FirebaseService;
import com.functions.utils.environment.Environment;
import com.functions.utils.environment.EnvironmentUtils;
import com.google.cloud.storage.Blob;
import com.google.cloud.storage.Bucket;
import com.google.firebase.cloud.StorageClient;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.util.Map;
import javax.imageio.ImageIO;
import org.junit.Test;

public class PassPhotoTest {
    @Test
    public void rejectsInvalidOrganisersBeforeInitialisingFirebase() {
        try (var firebase = mockStatic(FirebaseService.class)) {
            assertTrue(PassPhoto.find(null).isEmpty());
            assertTrue(PassPhoto.find(" ").isEmpty());
            assertTrue(PassPhoto.find("other/user").isEmpty());
            firebase.verifyNoInteractions();
        }
    }

    @Test
    public void loadsValidMetadataAndFallsBackForMissingOrInvalidPhotos() {
        var client = mock(StorageClient.class);
        var bucket = mock(Bucket.class);
        var blob = mock(Blob.class);
        when(client.bucket("socialsports-44162.appspot.com")).thenReturn(bucket);
        when(bucket.get("users/owner/passes/poster.png")).thenReturn(blob);
        when(blob.getSize()).thenReturn(100L);
        when(blob.getMetadata()).thenReturn(Map.of("background", "#abcdef", "foreground", "#000000"));
        try (var firebase = mockStatic(FirebaseService.class);
             var env = mockStatic(EnvironmentUtils.class);
             var storage = mockStatic(StorageClient.class)) {
            env.when(EnvironmentUtils::getEnvironment).thenReturn(Environment.DEVELOPMENT);
            storage.when(StorageClient::getInstance).thenReturn(client);
            var photo = PassPhoto.find("owner").orElseThrow();
            firebase.verify(FirebaseService::ensureInitialized);
            assertEquals("#abcdef", photo.background());
            assertEquals("#000000", photo.foreground());
            assertTrue(photo.posterUrl().endsWith("/o/users%2Fowner%2Fpasses%2Fposter.png?alt=media"));
            assertTrue(PassPhoto.find("missing").isEmpty());
            when(blob.getSize()).thenReturn(6_000_001L);
            assertTrue(PassPhoto.find("owner").isEmpty());
            when(blob.getSize()).thenReturn(100L);
            when(blob.getMetadata()).thenReturn(Map.of("background", "#ffffff", "foreground", "#abcdef"));
            assertTrue(PassPhoto.find("owner").isEmpty());
        }
    }

    @Test
    public void fallsBackWhenConfigurationOrStorageFails() {
        try (var firebase = mockStatic(FirebaseService.class);
             var env = mockStatic(EnvironmentUtils.class);
             var storage = mockStatic(StorageClient.class)) {
            assertTrue(PassPhoto.find("owner").isEmpty());
            storage.verifyNoInteractions();
            env.when(EnvironmentUtils::getEnvironment).thenReturn(Environment.DEVELOPMENT);
            storage.when(StorageClient::getInstance).thenThrow(new IllegalStateException("Storage unavailable"));
            assertTrue(PassPhoto.find("owner").isEmpty());
            storage.verify(StorageClient::getInstance);
            firebase.when(FirebaseService::ensureInitialized).thenThrow(new IllegalStateException("Firebase unavailable"));
            assertTrue(PassPhoto.find("owner").isEmpty());
        }
    }

    @Test
    public void acceptsOnlyReadablePngsWithPosterDimensions() throws Exception {
        var blob = mock(Blob.class);
        var photo = new PassPhoto(blob, "#ffffff", "#000000", "");
        var bytes = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(1080, 1350, BufferedImage.TYPE_INT_RGB), "png", bytes);
        var poster = bytes.toByteArray();
        bytes.reset();
        ImageIO.write(new BufferedImage(10, 10, BufferedImage.TYPE_INT_RGB), "png", bytes);
        when(blob.getContent(any(Blob.BlobSourceOption.class))).thenReturn(poster, bytes.toByteArray(), new byte[0]);
        assertArrayEquals(poster, photo.artwork().orElseThrow());
        assertTrue(photo.artwork().isEmpty());
        assertTrue(photo.artwork().isEmpty());
    }
}
