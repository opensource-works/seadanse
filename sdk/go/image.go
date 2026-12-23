package seadanse

import (
	"bytes"
	"os"
)

const maxImageBytes = 10 * 1024 * 1024

// Image is a starting image: [ImageFile] or [ImageBytes]. It must be a JPEG, PNG
// or WebP of at most 10 MiB. The type is read from the image bytes, not from the
// file name.
type Image interface {
	read() ([]byte, error)
}

// ImageFile reads the image from a file.
func ImageFile(path string) Image { return imageFile(path) }

// ImageBytes uses an image that is already in memory.
func ImageBytes(data []byte) Image { return imageBytes(data) }

type imageFile string

func (path imageFile) read() ([]byte, error) {
	// The size is checked first, so a huge file is never read into memory.
	info, err := os.Stat(string(path))
	if err == nil {
		if err := checkImageSize(info.Size()); err != nil {
			return nil, err
		}
		var data []byte
		if data, err = os.ReadFile(string(path)); err == nil {
			return data, nil
		}
	}
	failure := invalidArgument("The image file could not be read: " + string(path))
	failure.cause = err
	return nil, failure
}

type imageBytes []byte

func (data imageBytes) read() ([]byte, error) { return data, nil }

func checkImageSize(size int64) error {
	if size > maxImageBytes {
		return &Error{
			Code:    CodeImageTooLarge,
			Message: "The image must be at most 10 MiB.",
		}
	}
	if size <= 0 {
		return invalidArgument("The image is empty.")
	}
	return nil
}

func detectImageType(data []byte) (string, error) {
	switch {
	case bytes.HasPrefix(data, []byte("\xff\xd8\xff")):
		return ContentTypeJPEG, nil
	case bytes.HasPrefix(data, []byte("\x89PNG\r\n\x1a\n")):
		return ContentTypePNG, nil
	// "RIFF" <size> "WEBP"
	case len(data) >= 12 && string(data[:4]) == "RIFF" && string(data[8:12]) == "WEBP":
		return ContentTypeWebP, nil
	}
	return "", unsupportedImage()
}

func unsupportedImage() *Error {
	return &Error{
		Code:    CodeUnsupportedImageType,
		Message: "The image must be a JPEG, PNG or WebP file.",
	}
}
