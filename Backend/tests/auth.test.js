const request = require("supertest");
const mongoose = require("mongoose");
const app = require("../app");

afterAll(async () => {
    await mongoose.disconnect();
});

describe("Authentication APIs", () => {
    test("Register User Successfully", async () => {
        const res = await request(app)
            .post("/api/auth/register")
            .send({
                username: "test_file",
                email: "testfile@gmail.com",
                password: "Password123"
            });

        console.log(res.body);

        expect(res.statusCode).toBe(201);
    });
});