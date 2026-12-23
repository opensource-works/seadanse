package seadanse_test

import (
	"context"
	"errors"
	"fmt"
	"log"
	"os"
	"time"

	seadanse "github.com/opensource-works/seadanse/sdk/go"
)

// Make a video from an image.
func Example() {
	ctx := context.Background()
	client, err := seadanse.NewClient() // reads SEADANSE_API_KEY
	if err != nil {
		log.Fatal(err)
	}

	// A quote is free and reserves nothing.
	quote, err := client.Quote(ctx, seadanse.QuoteParams{
		Model:           seadanse.ModelSeedance20Mini,
		DurationSeconds: 4,
		Resolution:      "480p",
	})
	if err != nil {
		log.Fatal(err)
	}

	video, err := client.GenerateVideo(ctx, seadanse.GenerateVideoParams{
		Model:           seadanse.ModelSeedance20Mini,
		DurationSeconds: 4,
		Resolution:      "480p",
		Prompt:          "The woman turns to the camera and smiles, slow push-in",
		Image:           seadanse.ImageFile("./photo.jpg"),
		MaxCredits:      &quote.Credits,
		RequestID:       "order-1042-video-1",
		OutputPath:      "./video.mp4",
	})
	if err != nil {
		log.Fatal(err)
	}
	fmt.Println(video.RunID, video.Credits)
}

// Submit first and collect the video later, for example in a queue or a web
// request.
func ExampleClient_CreateGeneration() {
	ctx := context.Background()
	client, err := seadanse.NewClient()
	if err != nil {
		log.Fatal(err)
	}

	image, err := client.UploadImage(ctx, seadanse.ImageFile("./photo.jpg"))
	if err != nil {
		log.Fatal(err)
	}
	submission, err := client.CreateGeneration(ctx, seadanse.GenerationParams{
		Model:           seadanse.ModelSeedance20Mini,
		Prompt:          "The woman turns to the camera and smiles",
		DurationSeconds: 4,
		Resolution:      "480p",
		ImageAssetID:    image.AssetID,
		MaxCredits:      seadanse.Int(100),
		RequestID:       "order-1042-video-1",
	})
	if err != nil {
		log.Fatal(err)
	}
	// Store submission.RunID, then continue here or in another process.

	generation, err := client.WaitForGeneration(ctx, submission.RunID, nil)
	if err != nil {
		log.Fatal(err)
	}
	mp4, err := client.DownloadFile(ctx, generation.RunID, generation.Files[0].ID)
	if err != nil {
		log.Fatal(err)
	}
	if err := os.WriteFile("video.mp4", mp4, 0o644); err != nil {
		log.Fatal(err)
	}
}

// Continue a run that was still going when the wait ended.
func ExampleError() {
	ctx := context.Background()
	client, err := seadanse.NewClient()
	if err != nil {
		log.Fatal(err)
	}

	_, err = client.GenerateVideo(ctx, seadanse.GenerateVideoParams{
		Model:     seadanse.ModelSeedance20Mini,
		Prompt:    "A quiet mountain sunrise, slow camera movement",
		RequestID: "order-1042-video-2",
	})
	var apiErr *seadanse.Error
	if errors.As(err, &apiErr) && apiErr.Code == seadanse.CodeWaitTimeout {
		_, err = client.WaitForGeneration(ctx, apiErr.RunID, nil)
	}
	if err != nil {
		log.Fatal(err)
	}
}

func ExampleNewClient() {
	client, err := seadanse.NewClient(
		seadanse.WithAPIKey("sd_live_..."),           // default: SEADANSE_API_KEY
		seadanse.WithTimeout(2*time.Minute),          // one API request
		seadanse.WithTransferTimeout(10*time.Minute), // one image upload or video download
		seadanse.WithMaxRetries(2),
	)
	if err != nil {
		log.Fatal(err)
	}
	fmt.Println(client) // the API key is not shown
	// Output: seadanse.Client(https://seadanse.com/api/v1)
}
