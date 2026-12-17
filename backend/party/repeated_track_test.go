package party

import "testing"

func repeatedTrackQueue() *PlaybackState {
	return &PlaybackState{
		Queue: []*Track{
			{VideoId: "A", Title: "A played"},
			{VideoId: "B", Title: "B playing"},
			{VideoId: "A", Title: "A upcoming"},
			{VideoId: "C", Title: "C upcoming"},
		},
		QueueIndex: 1,
	}
}

func TestRepeatedTrackRemove(t *testing.T) {
	queue := repeatedTrackQueue()
	if !queue.RemoveUpcoming(nil, "A") {
		t.Fatal("Remove rejected")
	}
	if queue.QueueIndex != 1 || queue.Queue[0].Title != "A played" || queue.Queue[2].VideoId != "C" {
		t.Errorf("Unexpected queue after removal: %s, %s, %s, index %d",
			queue.Queue[0].Title, queue.Queue[1].Title, queue.Queue[2].Title, queue.QueueIndex)
	}
}

func TestRepeatedTrackMove(t *testing.T) {
	queue := repeatedTrackQueue()
	if !queue.MoveUpcoming(nil, 2, 3, "A") {
		t.Fatal("Move of the upcoming A after C rejected")
	}
	if queue.QueueIndex != 1 || queue.Queue[3].Title != "A upcoming" {
		t.Fatal("Wrong occurrence moved")
	}
}
